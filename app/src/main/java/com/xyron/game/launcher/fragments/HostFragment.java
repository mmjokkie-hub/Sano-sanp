package com.xyron.game.launcher.fragments;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.xyron.game.R;
import com.xyron.game.launcher.MainActivity;
import com.xyron.game.launcher.util.ButtonAnimator;
import com.xyron.game.launcher.util.HostShellEngine;
import com.xyron.game.launcher.util.LocalHostManager;
import com.xyron.game.launcher.util.PinggyTunnelManager;
import com.xyron.game.launcher.util.TermuxHostBridge;

public class HostFragment extends Fragment {
    private static final long AUTO_REFRESH_INTERVAL_MS = 1200L;
    private static final String ACCESS_LOCAL = "local";
    private static final String ACCESS_LAN = "lan";
    private static final String ACCESS_REMOTE = "remote";
    private TextView statusBadge;
    private TextView statusTitle;
    private TextView statusBody;
    private TextView workspaceValue;
    private TextView loopbackValue;
    private TextView hostActionNote;
    private TextView hostJoinInfo;
    private TextView localAddressValue;
    private TextView lanAddressValue;
    private TextView remoteAccessValue;
    private TextView bootButton;
    private TextView stopButton;
    private TextView remoteTunnelButton;
    private View rootView;
    private volatile boolean hostActionInFlight;
    private volatile boolean remoteTunnelActionInFlight;
    private String selectedAccessMode = ACCESS_LOCAL;
    private final Runnable autoRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isAdded() || rootView == null) {
                return;
            }
            refreshState();
            rootView.removeCallbacks(this);
            rootView.postDelayed(this, AUTO_REFRESH_INTERVAL_MS);
        }
    };

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_host, container, false);
        rootView = root;

        statusBadge = root.findViewById(R.id.host_status_badge);
        statusTitle = root.findViewById(R.id.host_status_title);
        statusBody = root.findViewById(R.id.host_status_body);
        workspaceValue = root.findViewById(R.id.host_workspace_value);
        loopbackValue = root.findViewById(R.id.host_loopback_value);
        hostActionNote = root.findViewById(R.id.host_action_note);
        hostJoinInfo = root.findViewById(R.id.host_join_info);
        localAddressValue = root.findViewById(R.id.host_local_address_value);
        lanAddressValue = root.findViewById(R.id.host_lan_address_value);
        remoteAccessValue = root.findViewById(R.id.host_remote_access_value);
        bootButton = root.findViewById(R.id.button_boot_host);
        stopButton = root.findViewById(R.id.button_stop_local_host);
        remoteTunnelButton = root.findViewById(R.id.button_host_pinggy);

        bindAction(bootButton, this::bootLocalHostRuntime);
        bindAction(stopButton, this::stopLocalHostRuntime);
        bindAction(root.findViewById(R.id.host_local_access_option), this::useSameDeviceAccess);
        bindAction(root.findViewById(R.id.host_lan_access_option), this::useLanAccess);
        bindAction(root.findViewById(R.id.host_remote_access_option), this::startRemoteTunnel);
        bindAction(root.findViewById(R.id.button_host_copy_lan), this::useSameDeviceAccess);
        bindAction(root.findViewById(R.id.button_host_refresh_join), this::useLanAccess);
        bindAction(remoteTunnelButton, this::startRemoteTunnel);
        bindAction(root.findViewById(R.id.button_open_server_files), this::openFilesTab);

        refreshState();
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshState();
        startAutoRefresh();
    }

    @Override
    public void onPause() {
        stopAutoRefresh();
        super.onPause();
    }

    private void bindAction(View button, Runnable action) {
        if (button == null || getContext() == null) {
            return;
        }
        button.setOnTouchListener(new ButtonAnimator(getContext(), button));
        button.setOnClickListener(v -> {
            if (!button.isEnabled()) {
                return;
            }
            action.run();
        });
    }

    private void bootLocalHostRuntime() {
        runHostAction(true);
    }

    private void stopLocalHostRuntime() {
        runHostAction(false);
    }

    private void runHostAction(boolean start) {
        if (getContext() == null) {
            return;
        }
        if (hostActionInFlight) {
            return;
        }

        boolean hostRunning = HostShellEngine.isHostRunning(requireContext());
        boolean hostStarting = HostShellEngine.isHostStarting(requireContext());
        if (start && (hostRunning || hostStarting)) {
            Toast.makeText(requireContext(), "The host is already running or starting.", Toast.LENGTH_SHORT).show();
            refreshState();
            return;
        }
        if (!start && !hostRunning && !hostStarting) {
            Toast.makeText(requireContext(), "The host is already stopped.", Toast.LENGTH_SHORT).show();
            refreshState();
            return;
        }

        hostActionInFlight = true;
        refreshButtons(hostRunning, HostShellEngine.isHostReady(requireContext()), hostStarting);
        final Context appContext = requireContext().getApplicationContext();

        new Thread(() -> {
            HostShellEngine.CommandResult result = start
                    ? HostShellEngine.bootHost(appContext)
                    : HostShellEngine.execute(appContext, "host stop");
            if (!start) {
                PinggyTunnelManager.stopTunnel(appContext);
            }

            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    hostActionInFlight = false;
                    Toast.makeText(requireContext(), extractToastMessage(result), Toast.LENGTH_LONG).show();
                    refreshState();
                });
            }
        }, start ? "xyron-host-boot" : "xyron-host-stop").start();
    }

    private String extractToastMessage(HostShellEngine.CommandResult result) {
        if (result == null || TextUtils.isEmpty(result.output)) {
            return "Host operation finished.";
        }

        String output = result.output.trim();
        String[] lines = output.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine == null ? "" : rawLine.trim();
            if (line.isEmpty() || "Quick host flow".equalsIgnoreCase(line)) {
                continue;
            }
            String normalized = line.toLowerCase(java.util.Locale.US);
            if (normalized.contains("failed")
                    || normalized.contains("error")
                    || normalized.contains("process exited")
                    || normalized.contains("could not")
                    || normalized.contains("server ready")) {
                return line;
            }
        }
        for (String rawLine : lines) {
            String line = rawLine == null ? "" : rawLine.trim();
            if (!line.isEmpty() && !"Quick host flow".equalsIgnoreCase(line)) {
                return line;
            }
        }
        return output;
    }

    private void useSameDeviceAccess() {
        runAccessHostAction(ACCESS_LOCAL, false);
    }

    private void useLanAccess() {
        runAccessHostAction(ACCESS_LAN, true);
    }

    private void runAccessHostAction(String accessMode, boolean copyLanAfterStart) {
        if (getContext() == null) {
            return;
        }
        if (hostActionInFlight || remoteTunnelActionInFlight) {
            Toast.makeText(getContext(), "Wait for the current action to finish.", Toast.LENGTH_SHORT).show();
            return;
        }

        selectedAccessMode = accessMode;
        hostActionInFlight = true;
        refreshButtons(
                HostShellEngine.isHostRunning(requireContext()),
                HostShellEngine.isHostReady(requireContext()),
                HostShellEngine.isHostStarting(requireContext())
        );

        final Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            PinggyTunnelManager.stopTunnel(appContext);

            boolean hostAlreadyAvailable = HostShellEngine.isHostReady(appContext)
                    || HostShellEngine.isHostRunning(appContext)
                    || HostShellEngine.isHostStarting(appContext);
            HostShellEngine.CommandResult result = hostAlreadyAvailable
                    ? HostShellEngine.CommandResult.success("Local host is already running.", false, true)
                    : HostShellEngine.bootHost(appContext);

            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    hostActionInFlight = false;
                    if (result != null && result.success) {
                        if (copyLanAfterStart) {
                            copyLanAddress();
                        } else {
                            Toast.makeText(
                                    requireContext(),
                                    "This device selected: " + LocalHostManager.getLoopbackAddress(),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    } else {
                        Toast.makeText(requireContext(), extractToastMessage(result), Toast.LENGTH_LONG).show();
                    }
                    refreshState();
                });
            }
        }, ACCESS_LAN.equals(accessMode) ? "xyron-host-lan-mode" : "xyron-host-local-mode").start();
    }

    private void refreshJoinInfo() {
        if (getContext() == null) {
            return;
        }
        LocalHostManager.prepareSharedWorkspace(requireContext());
        String loopback = LocalHostManager.getLoopbackAddress();
        String lanIp = LocalHostManager.getBestLanAddress();
        String lanAddress = TextUtils.isEmpty(lanIp)
                ? "Connect to Wi-Fi or hotspot"
                : lanIp + ":" + LocalHostManager.LOCAL_PORT;
        PinggyTunnelManager.TunnelState tunnelState = PinggyTunnelManager.getState(requireContext());
        boolean tunnelRunning = PinggyTunnelManager.isTunnelRunning(requireContext());
        boolean internalTunnelSupported = PinggyTunnelManager.isInternalTunnelSupported();
        boolean termuxReady = TermuxHostBridge.isTermuxInstalled(requireContext());
        String remoteMode;
        if (tunnelRunning && !TextUtils.isEmpty(tunnelState.publicUrl)) {
            remoteMode = tunnelState.publicUrl;
        } else if (tunnelRunning || tunnelState.isStarting()) {
            remoteMode = "Opening built-in tunnel via APK";
        } else if (tunnelState.isError()) {
            remoteMode = "Built-in tunnel failed. Tap to try again";
        } else if (internalTunnelSupported) {
            remoteMode = "Built into APK, no Termux needed";
        } else if (termuxReady) {
            remoteMode = "Termux fallback available";
        } else {
            remoteMode = "Use router port forwarding or Termux on non-ARM64 devices";
        }

        if (localAddressValue != null) {
            localAddressValue.setText(loopback);
        }
        if (lanAddressValue != null) {
            lanAddressValue.setText(lanAddress);
        }
        if (remoteAccessValue != null) {
            remoteAccessValue.setText(remoteMode);
        }
        if (hostJoinInfo != null) {
            StringBuilder helper = new StringBuilder();
            String effectiveMode = tunnelRunning ? ACCESS_REMOTE : selectedAccessMode;
            if (ACCESS_LAN.equals(effectiveMode)) {
                helper.append("Selected mode: same Wi-Fi\n");
                helper.append("Share: ").append(lanAddress).append("\n");
                helper.append("No remote tunnel. Single host listening on port 7777.");
            } else if (ACCESS_REMOTE.equals(effectiveMode)) {
                helper.append("Selected mode: remote access\n");
                if (tunnelRunning && !TextUtils.isEmpty(tunnelState.publicUrl)) {
                    helper.append("Share: ").append(tunnelState.publicUrl).append("\n");
                    helper.append("SA-MP ready format: numeric IP + port.");
                } else if (internalTunnelSupported) {
                    helper.append("Tap Remote access to open a Pinggy UDP tunnel via APK.");
                } else {
                    helper.append("Forward UDP 7777 on your router or use the Termux fallback.");
                }
            } else {
                helper.append("Selected mode: this device\n");
                helper.append("Connect on your phone: ").append(loopback).append("\n");
                helper.append("No remote tunnel. Ideal for solo testing.");
            }
            hostJoinInfo.setText(helper.toString());
        }
    }

    private void copyLanAddress() {
        if (getContext() == null) {
            return;
        }

        String lanIp = LocalHostManager.getBestLanAddress();
        if (TextUtils.isEmpty(lanIp)) {
            Toast.makeText(getContext(), "Connect your device to Wi-Fi or hotspot to get a LAN IP.", Toast.LENGTH_SHORT).show();
            return;
        }

        String address = lanIp + ":" + LocalHostManager.LOCAL_PORT;
        ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("xyron-host-lan", address));
            Toast.makeText(getContext(), "LAN address copied: " + address, Toast.LENGTH_SHORT).show();
        }
    }

    private void startRemoteTunnel() {
        if (getContext() == null) {
            return;
        }

        selectedAccessMode = ACCESS_REMOTE;
        if (remoteTunnelActionInFlight) {
            Toast.makeText(getContext(), "Remote tunnel is already starting.", Toast.LENGTH_SHORT).show();
            return;
        }

        PinggyTunnelManager.TunnelState tunnelState = PinggyTunnelManager.getState(requireContext());
        if (PinggyTunnelManager.isTunnelRunning(requireContext()) && !TextUtils.isEmpty(tunnelState.publicUrl)) {
            copyRemoteTunnelAddress();
            showRemoteAccessDialog(true);
            return;
        }

        final Context appContext = requireContext().getApplicationContext();
        remoteTunnelActionInFlight = true;
        refreshButtons(
                HostShellEngine.isHostRunning(requireContext()),
                HostShellEngine.isHostReady(requireContext()),
                HostShellEngine.isHostStarting(requireContext())
        );

        new Thread(() -> {
            PinggyTunnelManager.LaunchStatus tunnelStatus;
            if (!HostShellEngine.isHostReady(appContext)
                    && !HostShellEngine.isHostRunning(appContext)
                    && !HostShellEngine.isHostStarting(appContext)) {
                HostShellEngine.CommandResult bootResult = HostShellEngine.bootHost(appContext);
                if (bootResult == null || !bootResult.success) {
                    String message = extractToastMessage(bootResult);
                    tunnelStatus = PinggyTunnelManager.LaunchStatus.failure(
                            "Start the local host before opening the tunnel. " + message
                    );
                } else {
                    tunnelStatus = PinggyTunnelManager.startTunnel(appContext);
                }
            } else {
                tunnelStatus = PinggyTunnelManager.startTunnel(appContext);
            }

            if (!tunnelStatus.success
                    && !PinggyTunnelManager.isInternalTunnelSupported()
                    && TermuxHostBridge.isTermuxInstalled(appContext)) {
                TermuxHostBridge.LaunchStatus termuxStatus =
                        TermuxHostBridge.prepareAndStartPinggyUdp(appContext);
                tunnelStatus = termuxStatus.success
                        ? PinggyTunnelManager.LaunchStatus.success(termuxStatus.message, "")
                        : PinggyTunnelManager.LaunchStatus.failure(termuxStatus.message);
            }

            PinggyTunnelManager.LaunchStatus finalStatus = tunnelStatus;
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    remoteTunnelActionInFlight = false;
                    Toast.makeText(requireContext(), finalStatus.message, Toast.LENGTH_LONG).show();
                    refreshState();
                    showRemoteAccessDialog(finalStatus.success);
                });
            }
        }, "xyron-remote-tunnel").start();
    }

    private void copyRemoteTunnelAddress() {
        if (getContext() == null) {
            return;
        }

        String publicUrl = PinggyTunnelManager.getPublicUrl(requireContext());
        if (TextUtils.isEmpty(publicUrl)) {
            Toast.makeText(getContext(), "Public address has not appeared yet.", Toast.LENGTH_SHORT).show();
            return;
        }

        ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("xyron-host-tunnel", publicUrl));
            Toast.makeText(getContext(), "Tunnel copied: " + publicUrl, Toast.LENGTH_SHORT).show();
        }
    }

    private void showRemoteAccessDialog(boolean tunnelStarted) {
        if (getContext() == null) {
            return;
        }

        PinggyTunnelManager.TunnelState tunnelState = PinggyTunnelManager.getState(requireContext());
        boolean internalTunnelSupported = PinggyTunnelManager.isInternalTunnelSupported();
        boolean termuxReady = TermuxHostBridge.isTermuxInstalled(requireContext());
        StringBuilder message = new StringBuilder();
        message.append(LocalHostManager.buildJoinInfo());
        message.append("\n\n");
        if (!TextUtils.isEmpty(tunnelState.publicUrl)) {
            message.append("Remote tunnel online via APK:\n");
            message.append(tunnelState.publicUrl);
            message.append("\n\nShare this address with players joining over the internet.");
        } else if (PinggyTunnelManager.isTunnelRunning(requireContext()) || tunnelState.isStarting()) {
            message.append("The built-in tunnel engine is opening Pinggy UDP. The public address will appear here once ready.");
        } else if (tunnelState.isError()) {
            message.append(tunnelState.note);
            message.append("\n\nTap Remote access to try again.");
        } else if (internalTunnelSupported) {
            message.append(tunnelStarted
                    ? "The launcher started the remote tunnel. If mobile data drops, tap again."
                    : "This APK includes a built-in engine for Pinggy UDP without Termux.");
        } else if (termuxReady) {
            message.append("This device does not expose ARM64 for the built-in tunnel engine. Termux fallback is available.");
        } else {
            message.append("This device does not expose ARM64 for the built-in engine. Forward UDP 7777 on your router or use Termux.");
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                .setTitle("Remote access")
                .setMessage(message.toString())
                .setNegativeButton("Close", null)
                .setNeutralButton("Copy LAN IP", (dialog, which) -> copyLanAddress());

        if (!TextUtils.isEmpty(tunnelState.publicUrl)) {
            builder.setPositiveButton("Copy tunnel", (dialog, which) -> copyRemoteTunnelAddress());
        } else if (termuxReady || internalTunnelSupported) {
            builder.setPositiveButton("Open files", (dialog, which) -> openFilesTab());
        }

        builder.show();
    }

    private void openFilesTab() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openTab(MainActivity.TAB_HOST_FILES);
        }
    }

    private void refreshState() {
        if (getContext() == null) {
            return;
        }

        LocalHostManager.HostState state = LocalHostManager.getState(requireContext());
        boolean hostRunning = HostShellEngine.isHostRunning(requireContext());
        boolean hostReady = HostShellEngine.isHostReady(requireContext());
        boolean hostStarting = HostShellEngine.isHostStarting(requireContext());
        boolean hostErrored = HostShellEngine.isHostErrored(requireContext());
        String runtimeMessage = HostShellEngine.getHostStatusMessage(requireContext());
        if (workspaceValue != null) {
            String sharedPath = LocalHostManager.getSharedWorkspacePath();
            workspaceValue.setText(state.workspacePrepared
                    ? state.workspacePath + "\nDownloads: " + sharedPath
                    : "The local host base is not prepared yet.");
        }

        if (loopbackValue != null) {
            String loopbackLabel;
            if (state.loopbackSelected) {
                loopbackLabel = state.loopbackAddress + " active in launcher";
            } else if (state.loopbackSaved) {
                loopbackLabel = state.loopbackAddress + " saved, not active";
            } else {
                loopbackLabel = state.loopbackAddress + " not saved yet";
            }
            loopbackValue.setText(loopbackLabel);
        }

        if (statusTitle != null) {
            if (hostReady) {
                statusTitle.setText("Local server online");
            } else if (hostRunning || hostStarting) {
                statusTitle.setText("Local runtime running");
            } else if (hostErrored) {
                statusTitle.setText("Failed to start host");
            } else if (!state.workspacePrepared) {
                statusTitle.setText("Preparing local host");
            } else if (HostShellEngine.hasRuntimeCandidate(requireContext())) {
                statusTitle.setText("Local runtime found");
            } else {
                statusTitle.setText("Local base ready");
            }
        }

        if (statusBadge != null) {
            if (hostReady) {
                statusBadge.setText("ONLINE");
            } else if (hostRunning || hostStarting) {
                statusBadge.setText("STARTING");
            } else if (hostErrored) {
                statusBadge.setText("ERROR");
            } else if (HostShellEngine.hasRuntimeCandidate(requireContext())) {
                statusBadge.setText("READY");
            } else {
                statusBadge.setText("BASE");
            }
        }

        if (statusBody != null) {
            if (hostReady) {
                statusBody.setText("Local host is up on port 7777 and ready for local connections. Open Remote access to invite players over the internet.");
            } else if (hostRunning || hostStarting) {
                if (TextUtils.isEmpty(runtimeMessage)) {
                    statusBody.setText("The runtime started and is finishing local server boot now.");
                } else {
                    statusBody.setText(runtimeMessage);
                }
            } else if (hostErrored) {
                statusBody.setText(TextUtils.isEmpty(runtimeMessage)
                        ? "Host failed to start. Tap Start host to recheck setup and retry."
                        : runtimeMessage);
            } else if (!state.workspacePrepared) {
                statusBody.setText("Tap Start host to set up files, apply loopback, and start the local server automatically.");
            } else if (HostShellEngine.hasRuntimeCandidate(requireContext())) {
                statusBody.setText("Base files and ARM runtime are ready. Tap Start host to launch with one tap.");
            } else {
                statusBody.setText("Local folder structure exists, but this build lacks a compatible ARM host runtime.");
            }
        }

        if (hostActionNote != null) {
            if (hostActionInFlight) {
                hostActionNote.setText("Please wait for the current action to finish.");
            } else if (hostReady) {
                hostActionNote.setText("Host is online. Tap Stop host when you want to shut down the server.");
            } else if (hostRunning || hostStarting) {
                hostActionNote.setText("Start command sent. Waiting for server status to turn online.");
            } else if (hostErrored) {
                hostActionNote.setText("Last start attempt failed. Tap Start host to rebuild links and retry.");
            } else {
                hostActionNote.setText("Quick guide: start host, copy LAN IP for Wi-Fi, or open Remote access for internet play.");
            }
        }

        refreshButtons(hostRunning, hostReady, hostStarting);
        refreshJoinInfo();
    }

    private void startAutoRefresh() {
        if (rootView == null) {
            return;
        }
        rootView.removeCallbacks(autoRefreshRunnable);
        rootView.postDelayed(autoRefreshRunnable, AUTO_REFRESH_INTERVAL_MS);
    }

    private void stopAutoRefresh() {
        if (rootView != null) {
            rootView.removeCallbacks(autoRefreshRunnable);
        }
    }

    private void refreshButtons(boolean hostRunning, boolean hostReady, boolean hostStarting) {
        boolean hostBusyOrOnline = hostRunning || hostReady || hostStarting;
        boolean canStart = !hostActionInFlight && !hostBusyOrOnline;
        boolean canStop = !hostActionInFlight && hostBusyOrOnline;

        if (bootButton != null) {
            bootButton.setEnabled(canStart);
            bootButton.setAlpha(canStart ? 1f : 0.48f);
            if (hostActionInFlight && !hostBusyOrOnline) {
                bootButton.setText("Starting host...");
            } else if (hostReady) {
                bootButton.setText("Host online");
            } else if (hostStarting || hostRunning) {
                bootButton.setText("Starting host...");
            } else {
                bootButton.setText("Start host");
            }
        }

        if (stopButton != null) {
            stopButton.setEnabled(canStop);
            stopButton.setAlpha(canStop ? 1f : 0.48f);
            if (hostActionInFlight && hostBusyOrOnline) {
                stopButton.setText("Desligando...");
            } else {
                stopButton.setText("Stop host");
            }
        }

        if (remoteTunnelButton != null && getContext() != null) {
            PinggyTunnelManager.TunnelState tunnelState = PinggyTunnelManager.getState(requireContext());
            boolean tunnelRunning = PinggyTunnelManager.isTunnelRunning(requireContext());
            remoteTunnelButton.setEnabled(!remoteTunnelActionInFlight);
            remoteTunnelButton.setAlpha(remoteTunnelActionInFlight ? 0.56f : 1f);
            if (remoteTunnelActionInFlight) {
                remoteTunnelButton.setText("Opening tunnel...");
            } else if (tunnelRunning && !TextUtils.isEmpty(tunnelState.publicUrl)) {
                remoteTunnelButton.setText("Copy remote");
            } else if (tunnelRunning || tunnelState.isStarting()) {
                remoteTunnelButton.setText("Abrindo...");
            } else {
                remoteTunnelButton.setText("Remote access");
            }
        }
    }
}
