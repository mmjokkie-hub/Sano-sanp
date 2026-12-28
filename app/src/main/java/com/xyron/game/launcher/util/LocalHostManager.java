package com.xyron.game.launcher.util;

import android.content.Context;
import android.os.Environment;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

public final class LocalHostManager {
    public static final String LOCAL_HOST = "127.0.0.1";
    public static final int LOCAL_PORT = 7777;

    private static final String ROOT_DIR_NAME = "LocalHost";
    private static final String SHARED_ROOT_DIR_NAME = "XyronHost";
    private static final String SERVER_DIR_NAME = "server";
    private static final String BIN_DIR_NAME = "bin";
    private static final String COMPONENTS_DIR_NAME = "components";
    private static final String SCRIPTFILES_DIR_NAME = "scriptfiles";
    private static final String GAMEMODES_DIR_NAME = "gamemodes";
    private static final String PLUGINS_DIR_NAME = "plugins";
    private static final String LOGS_DIR_NAME = "logs";
    private static final String EDITOR_DIR_NAME = "editor";
    private static final String EDITOR_PROJECTS_DIR_NAME = "projects";
    private static final String EDITOR_INCLUDE_DIR_NAME = "include";
    private static final String EDITOR_README_FILE_NAME = "EDITOR-README.txt";
    private static final String README_FILE_NAME = "README.txt";
    private static final String TERMUX_README_FILE_NAME = "TERMUX-SETUP.txt";
    private static final String REMOTE_ACCESS_FILE_NAME = "REMOTE-ACCESS.txt";
    private static final String PINGGY_SCRIPT_FILE_NAME = "start-pinggy-udp.sh";
    private static final String SERVER_CFG_FILE_NAME = "server.cfg";
    private static final String OMP_CONFIG_FILE_NAME = "config.json";
    private static final String START_SCRIPT_FILE_NAME = "start-host.sh";
    private static final String PLACEHOLDER_FILE_NAME = "blank.README.txt";
    private static File resolvedSharedRootDir;

    private LocalHostManager() {
    }

    public static HostState getState(Context context) {
        File rootDir = getRootDir(context);
        File serverDir = getServerDir(context);
        File sharedRootDir = getSharedRootDir(context);
        boolean localPrepared = rootDir != null
                && serverDir != null
                && new File(rootDir, README_FILE_NAME).exists()
                && new File(serverDir, SERVER_CFG_FILE_NAME).exists();
        boolean sharedPrepared = sharedRootDir != null
                && new File(sharedRootDir, README_FILE_NAME).exists()
                && new File(sharedRootDir, START_SCRIPT_FILE_NAME).exists()
                && new File(new File(sharedRootDir, SERVER_DIR_NAME), SERVER_CFG_FILE_NAME).exists();
        boolean prepared = localPrepared && sharedPrepared;

        boolean loopbackSaved = false;
        boolean loopbackSelected = false;

        if (context != null) {
            List<ServerConfigManager.ServerOption> options = ServerConfigManager.getAvailableServers(context);
            for (ServerConfigManager.ServerOption option : options) {
                if (option.matches(LOCAL_HOST, LOCAL_PORT)) {
                    loopbackSaved = true;
                    break;
                }
            }

            ServerConfigManager.ServerOption selected = ServerConfigManager.getSelectedServer(context);
            loopbackSelected = selected != null && selected.matches(LOCAL_HOST, LOCAL_PORT);
        }

        return new HostState(
                prepared,
                false,
                loopbackSaved,
                loopbackSelected,
                rootDir == null ? "" : rootDir.getAbsolutePath(),
                getLoopbackAddress()
        );
    }

    public static boolean prepareWorkspace(Context context) {
        File rootDir = getRootDir(context);
        File serverDir = getServerDir(context);
        if (rootDir == null || serverDir == null) {
            return false;
        }

        File binDir = new File(rootDir, BIN_DIR_NAME);
        File componentsDir = new File(serverDir, COMPONENTS_DIR_NAME);
        File scriptfilesDir = new File(serverDir, SCRIPTFILES_DIR_NAME);
        File gamemodesDir = new File(serverDir, GAMEMODES_DIR_NAME);
        File pluginsDir = new File(serverDir, PLUGINS_DIR_NAME);
        File logsDir = new File(serverDir, LOGS_DIR_NAME);

        if (!ensureDir(rootDir)
                || !ensureDir(serverDir)
                || !ensureDir(binDir)
                || !ensureDir(componentsDir)
                || !ensureDir(scriptfilesDir)
                || !ensureDir(gamemodesDir)
                || !ensureDir(pluginsDir)
                || !ensureDir(logsDir)) {
            return false;
        }

        boolean readmeSaved = writeTextIfMissing(new File(rootDir, README_FILE_NAME), buildReadme(rootDir));
        boolean cfgSaved = writeTextIfMissing(new File(serverDir, SERVER_CFG_FILE_NAME), buildServerCfg());
        boolean componentsSaved = writeTextIfMissing(new File(componentsDir, PLACEHOLDER_FILE_NAME), buildComponentsPlaceholder());
        boolean gmSaved = writeTextIfMissing(new File(gamemodesDir, PLACEHOLDER_FILE_NAME), buildGamemodePlaceholder());
        boolean pluginsSaved = writeTextIfMissing(new File(pluginsDir, PLACEHOLDER_FILE_NAME), buildPluginPlaceholder());
        migrateGeneratedServerCfg(new File(serverDir, SERVER_CFG_FILE_NAME));

        return readmeSaved && cfgSaved && componentsSaved && gmSaved && pluginsSaved;
    }

    public static ServerConfigManager.ServerOption addLoopbackServer(Context context) {
        return ServerConfigManager.addOrUpdateServer(context, "Local server", LOCAL_HOST, LOCAL_PORT, false);
    }

    public static boolean selectLoopbackServer(Context context) {
        ServerConfigManager.ServerOption option = addLoopbackServer(context);
        return option.isValid() && ServerConfigManager.saveSelectedServer(context, option);
    }

    public static boolean prepareSharedWorkspace(Context context) {
        File rootDir = getSharedRootDir(context);
        if (rootDir == null) {
            return false;
        }

        File serverDir = new File(rootDir, SERVER_DIR_NAME);
        File binDir = new File(rootDir, BIN_DIR_NAME);
        File logsDir = new File(rootDir, LOGS_DIR_NAME);
        File editorDir = new File(rootDir, EDITOR_DIR_NAME);
        File editorProjectsDir = new File(editorDir, EDITOR_PROJECTS_DIR_NAME);
        File editorIncludeDir = new File(editorDir, EDITOR_INCLUDE_DIR_NAME);
        File componentsDir = new File(serverDir, COMPONENTS_DIR_NAME);
        File scriptfilesDir = new File(serverDir, SCRIPTFILES_DIR_NAME);
        File gamemodesDir = new File(serverDir, GAMEMODES_DIR_NAME);
        File pluginsDir = new File(serverDir, PLUGINS_DIR_NAME);

        if (!ensureDir(rootDir)
                || !ensureDir(serverDir)
                || !ensureDir(binDir)
                || !ensureDir(logsDir)
                || !ensureDir(editorDir)
                || !ensureDir(editorProjectsDir)
                || !ensureDir(editorIncludeDir)
                || !ensureDir(componentsDir)
                || !ensureDir(scriptfilesDir)
                || !ensureDir(gamemodesDir)
                || !ensureDir(pluginsDir)) {
            return false;
        }

        boolean localPrepared = prepareWorkspace(context);
        boolean readmeSaved = writeTextIfMissing(new File(rootDir, README_FILE_NAME), buildSharedReadme(rootDir));
        boolean termuxSaved = writeTextIfMissing(new File(rootDir, TERMUX_README_FILE_NAME), buildTermuxSetup(rootDir));
        boolean remoteSaved = writeText(new File(rootDir, REMOTE_ACCESS_FILE_NAME), buildRemoteAccessGuide(rootDir));
        boolean pinggyScriptSaved = writeText(new File(rootDir, PINGGY_SCRIPT_FILE_NAME), buildPinggyUdpScript());
        boolean editorReadmeSaved = writeTextIfMissing(new File(editorDir, EDITOR_README_FILE_NAME), buildEditorReadme(rootDir));
        boolean cfgSaved = writeTextIfMissing(new File(serverDir, SERVER_CFG_FILE_NAME), buildServerCfg());
        boolean ompSaved = writeTextIfMissing(new File(serverDir, OMP_CONFIG_FILE_NAME), buildOmpConfig());
        boolean startSaved = writeTextIfMissing(new File(rootDir, START_SCRIPT_FILE_NAME), buildTermuxStartScript());
        boolean componentsSaved = writeTextIfMissing(new File(componentsDir, PLACEHOLDER_FILE_NAME), buildComponentsPlaceholder());
        boolean gmSaved = writeTextIfMissing(new File(gamemodesDir, PLACEHOLDER_FILE_NAME), buildGamemodePlaceholder());
        boolean pluginSaved = writeTextIfMissing(new File(pluginsDir, PLACEHOLDER_FILE_NAME), buildPluginPlaceholder());
        boolean binSaved = writeTextIfMissing(new File(binDir, PLACEHOLDER_FILE_NAME), buildBinaryPlaceholder());
        migrateGeneratedServerCfg(new File(serverDir, SERVER_CFG_FILE_NAME));
        migrateGeneratedOmpConfig(new File(serverDir, OMP_CONFIG_FILE_NAME));

        return localPrepared && readmeSaved && termuxSaved && remoteSaved && pinggyScriptSaved && editorReadmeSaved && cfgSaved && ompSaved
                && startSaved && componentsSaved && gmSaved && pluginSaved && binSaved;
    }

    public static File getSharedRootDirectory() {
        return getSharedRootDir();
    }

    public static File getSharedServerDirectory() {
        File rootDir = getSharedRootDir();
        return rootDir == null ? null : new File(rootDir, SERVER_DIR_NAME);
    }

    public static File getSharedBinDirectory() {
        File rootDir = getSharedRootDir();
        return rootDir == null ? null : new File(rootDir, BIN_DIR_NAME);
    }

    public static File getSharedLogsDirectory() {
        File rootDir = getSharedRootDir();
        return rootDir == null ? null : new File(rootDir, LOGS_DIR_NAME);
    }

    public static File getSharedEditorRootDirectory() {
        File rootDir = getSharedRootDir();
        return rootDir == null ? null : new File(rootDir, EDITOR_DIR_NAME);
    }

    public static File getSharedEditorProjectsDirectory() {
        File editorRoot = getSharedEditorRootDirectory();
        return editorRoot == null ? null : new File(editorRoot, EDITOR_PROJECTS_DIR_NAME);
    }

    public static File getSharedEditorIncludeDirectory() {
        File editorRoot = getSharedEditorRootDirectory();
        return editorRoot == null ? null : new File(editorRoot, EDITOR_INCLUDE_DIR_NAME);
    }

    public static File getSharedRemoteAccessFile() {
        File rootDir = getSharedRootDir();
        return rootDir == null ? null : new File(rootDir, REMOTE_ACCESS_FILE_NAME);
    }

    public static File getSharedComponentsDirectory() {
        File serverDir = getSharedServerDirectory();
        return serverDir == null ? null : new File(serverDir, COMPONENTS_DIR_NAME);
    }

    public static File getSharedScriptfilesDirectory() {
        File serverDir = getSharedServerDirectory();
        return serverDir == null ? null : new File(serverDir, SCRIPTFILES_DIR_NAME);
    }

    public static File getSharedGamemodesDirectory() {
        File serverDir = getSharedServerDirectory();
        return serverDir == null ? null : new File(serverDir, GAMEMODES_DIR_NAME);
    }

    public static File getSharedPluginsDirectory() {
        File serverDir = getSharedServerDirectory();
        return serverDir == null ? null : new File(serverDir, PLUGINS_DIR_NAME);
    }

    public static File getSharedServerCfgFile() {
        File serverDir = getSharedServerDirectory();
        return serverDir == null ? null : new File(serverDir, SERVER_CFG_FILE_NAME);
    }

    public static File getSharedOmpConfigFile() {
        File serverDir = getSharedServerDirectory();
        return serverDir == null ? null : new File(serverDir, OMP_CONFIG_FILE_NAME);
    }

    public static String getSharedWorkspacePath() {
        File rootDir = getSharedRootDir();
        return rootDir == null ? "" : rootDir.getAbsolutePath();
    }

    public static String getSharedTermuxScriptPath() {
        String base = "$HOME/storage/downloads/" + SHARED_ROOT_DIR_NAME;
        return base + "/" + START_SCRIPT_FILE_NAME;
    }

    public static String getSharedPinggyScriptPath() {
        String base = "$HOME/storage/downloads/" + SHARED_ROOT_DIR_NAME;
        return base + "/" + PINGGY_SCRIPT_FILE_NAME;
    }

    public static String getLoopbackAddress() {
        return LOCAL_HOST + ":" + LOCAL_PORT;
    }

    public static boolean removePlaceholderFiles(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            return false;
        }

        boolean removedAny = false;
        File[] children = dir.listFiles();
        if (children == null) {
            return false;
        }

        for (File child : children) {
            if (child != null && child.isFile() && isPlaceholderFile(child) && child.delete()) {
                removedAny = true;
            }
        }
        return removedAny;
    }

    public static String buildServerFilesSnapshot() {
        File rootDir = getSharedRootDir();
        File serverDir = getSharedServerDirectory();
        if (rootDir == null || serverDir == null) {
            return "The shared host directory is not available yet.";
        }

        StringBuilder summary = new StringBuilder();
        summary.append("Editable folder:\n");
        summary.append(serverDir.getAbsolutePath()).append("\n\n");

        appendSingleFileSummary(summary, "server.cfg", getSharedServerCfgFile());
        appendSingleFileSummary(summary, "config.json", getSharedOmpConfigFile());
        summary.append("\n");

        appendDirectorySummary(summary, "gamemodes", getSharedGamemodesDirectory());
        appendDirectorySummary(summary, "scriptfiles", getSharedScriptfilesDirectory());
        appendDirectorySummary(summary, "plugins", getSharedPluginsDirectory());
        appendDirectorySummary(summary, "extra components", getSharedComponentsDirectory());
        appendDirectorySummary(summary, "bin", getSharedBinDirectory());
        return summary.toString().trim();
    }

    public static boolean activateGamemode(String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return false;
        }

        String trimmedName = fileName.trim();
        String gameModeName = trimmedName.toLowerCase(Locale.US).endsWith(".amx")
                ? trimmedName.substring(0, trimmedName.length() - 4)
                : trimmedName;
        if (TextUtils.isEmpty(gameModeName)) {
            return false;
        }

        boolean serverCfgSaved = updateServerCfgGamemode(gameModeName);
        boolean configSaved = updateOmpConfigGamemode(gameModeName);
        return serverCfgSaved && configSaved;
    }

    public static String getBestLanAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return "";
            }

            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (networkInterface == null || !networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }

                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress() || address.isLinkLocalAddress()) {
                        continue;
                    }

                    String hostAddress = address.getHostAddress();
                    if (!TextUtils.isEmpty(hostAddress)) {
                        return hostAddress;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public static String buildJoinInfo() {
        String lanIp = getBestLanAddress();
        StringBuilder info = new StringBuilder();
        info.append("Local server: ").append(getLoopbackAddress()).append("\n");
        if (TextUtils.isEmpty(lanIp)) {
            info.append("Local network: connect your phone to Wi-Fi or a hotspot to get a shareable IP.\n");
        } else {
            info.append("Same Wi-Fi/hotspot: ").append(lanIp).append(":").append(LOCAL_PORT).append("\n");
        }
        info.append("Internet access: use Remote access in Host. On ARM64, the APK opens Pinggy UDP without Termux.\n");
        info.append("Fallback: Termux/CLI or router port-forwarding if the built-in engine is unavailable.\n");
        info.append("Router internet access: forward UDP ").append(LOCAL_PORT).append(" on your router and share your public IP.");
        return info.toString();
    }

    private static File getRootDir(Context context) {
        if (context == null || context.getExternalFilesDir(null) == null) {
            return null;
        }
        return new File(context.getExternalFilesDir(null), ROOT_DIR_NAME);
    }

    private static File getServerDir(Context context) {
        File rootDir = getRootDir(context);
        return rootDir == null ? null : new File(rootDir, SERVER_DIR_NAME);
    }

    private static synchronized File getSharedRootDir(Context context) {
        File publicRootDir = getPublicSharedRootDir();
        if (isWritableSharedRoot(publicRootDir)) {
            resolvedSharedRootDir = publicRootDir;
            return resolvedSharedRootDir;
        }

        File appRootDir = getAppSharedRootDir(context);
        if (appRootDir != null) {
            resolvedSharedRootDir = appRootDir;
            return resolvedSharedRootDir;
        }

        resolvedSharedRootDir = publicRootDir;
        return resolvedSharedRootDir;
    }

    private static synchronized File getSharedRootDir() {
        if (resolvedSharedRootDir != null) {
            return resolvedSharedRootDir;
        }
        return getPublicSharedRootDir();
    }

    private static File getPublicSharedRootDir() {
        File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (downloadsDir == null) {
            return null;
        }
        return new File(downloadsDir, SHARED_ROOT_DIR_NAME);
    }

    private static File getAppSharedRootDir(Context context) {
        if (context == null || context.getExternalFilesDir(null) == null) {
            return null;
        }
        return new File(context.getExternalFilesDir(null), SHARED_ROOT_DIR_NAME);
    }

    private static boolean isWritableSharedRoot(File rootDir) {
        if (rootDir == null) {
            return false;
        }
        if (!rootDir.exists()) {
            File parent = rootDir.getParentFile();
            return parent != null && parent.exists() && parent.canWrite();
        }
        if (!rootDir.isDirectory() || !rootDir.canWrite()) {
            return false;
        }

        File probe = new File(rootDir, ".xyron-write-probe");
        try {
            if (probe.exists() && !probe.delete()) {
                return false;
            }
            try (FileOutputStream outputStream = new FileOutputStream(probe, false)) {
                outputStream.write(1);
                outputStream.flush();
            }
            return probe.delete() || !probe.exists();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean ensureDir(File dir) {
        return dir.exists() || dir.mkdirs();
    }

    private static boolean writeTextIfMissing(File file, String content) {
        if (file == null) {
            return false;
        }
        if (file.exists()) {
            return true;
        }
        return writeText(file, content);
    }

    private static boolean writeText(File file, String content) {
        if (file == null || TextUtils.isEmpty(content)) {
            return false;
        }

        File parent = file.getParentFile();
        if (parent != null && !ensureDir(parent)) {
            return false;
        }

        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), "UTF-8")) {
            writer.write(content);
            writer.flush();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String buildReadme(File rootDir) {
        String basePath = rootDir == null ? "Android/data/.../files/LocalHost" : rootDir.getAbsolutePath();
        return "Experimental local host for News RP launcher.\n"
                + "\n"
                + "The launcher sets up server files at:\n"
                + basePath + "\n"
                + "\n"
                + "App loopback address is " + getLoopbackAddress() + ".\n"
                + "\n"
                + "Supported Android-compatible SA-MP runtimes go in:\n"
                + basePath + "/" + SERVER_DIR_NAME + "\n"
                + "with components in " + basePath + "/" + SERVER_DIR_NAME + "/" + COMPONENTS_DIR_NAME + ".\n";
    }

    private static String buildServerCfg() {
        return "echo Executing Server Config...\n"
                + "lanmode 0\n"
                + "rcon_password changeme-local\n"
                + "maxplayers 32\n"
                + "port 7777\n"
                + "hostname News RP Local Host\n"
                + "gamemode0 blank 1\n"
                + "filterscripts\n"
                + "announce 0\n"
                + "query 1\n"
                + "weburl localhost\n"
                + "onfoot_rate 40\n"
                + "incar_rate 40\n"
                + "weapon_rate 40\n"
                + "stream_distance 200.0\n"
                + "stream_rate 1000\n";
    }

    private static String buildGamemodePlaceholder() {
        return "Place your compiled gamemode .amx files in this directory.\n";
    }

    private static String buildPluginPlaceholder() {
        return "Place server plugins or components here.\n";
    }

    private static String buildComponentsPlaceholder() {
        return "Place local runtime .so components here, e.g. server/components/Pawn.so.\n";
    }

    private static String buildBinaryPlaceholder() {
        return "Fallback folder for standalone server binaries.\n"
                + "The recommended layout is a full bundle in server/.\n"
                + "\n"
                + "Accepted bundle:\n"
                + "- server/samp-server\n"
                + "- server/samp03svr\n"
                + "- server/components/*.so\n"
                + "\n"
                + "Accepted fallbacks in bin/:\n"
                + "- samp03svr-arm\n"
                + "- samp-server (Linux x86, requires box86)\n"
                + "- samp03svr (Linux x86, requires box86)\n";
    }

    private static String buildSharedReadme(File rootDir) {
        String basePath = rootDir == null ? "/sdcard/Download/" + SHARED_ROOT_DIR_NAME : rootDir.getAbsolutePath();
        return "Local host bundle for Termux.\n"
                + "\n"
                + "Exported launcher directory:\n"
                + basePath + "\n"
                + "\n"
                + "Launcher loopback: " + getLoopbackAddress() + "\n"
                + "\n"
                + "Core files:\n"
                + "- server/server.cfg\n"
                + "- server/config.json\n"
                + "- server/samp-server\n"
                + "- server/components/\n"
                + "- start-host.sh\n"
                + "- bin/\n";
    }

    private static String buildEditorReadme(File rootDir) {
        String basePath = rootDir == null ? "/sdcard/Download/" + SHARED_ROOT_DIR_NAME : rootDir.getAbsolutePath();
        return "Built-in Pawn editor.\n"
                + "\n"
                + "Projects folder:\n"
                + basePath + "/" + EDITOR_DIR_NAME + "/" + EDITOR_PROJECTS_DIR_NAME + "\n"
                + "\n"
                + "Official includes:\n"
                + basePath + "/" + EDITOR_DIR_NAME + "/" + EDITOR_INCLUDE_DIR_NAME + "\n"
                + "\n"
                + "If you compile a .pwn inside server/gamemodes, the launcher can activate the resulting .amx on the host.\n";
    }

    private static String buildTermuxSetup(File rootDir) {
        String basePath = rootDir == null ? "/sdcard/Download/" + SHARED_ROOT_DIR_NAME : rootDir.getAbsolutePath();
        return "Termux setup\n"
                + "\n"
                + "1. Install the official Termux app.\n"
                + "2. In Termux, run termux-setup-storage.\n"
                + "3. In ~/.termux/termux.properties, set allow-external-apps=true.\n"
                + "4. In Android Settings, grant this launcher the extra permission\n"
                + "   \"Run commands in Termux environment\".\n"
                + "5. Place the server bundle in:\n"
                + "   " + basePath + "/server\n"
                + "   with components in " + basePath + "/server/components\n"
                + "   or use fallback in " + basePath + "/bin\n"
                + "6. The launcher can ask Termux to run:\n"
                + "   " + getSharedTermuxScriptPath() + "\n";
    }

    private static String buildOmpConfig() {
        return "{\n"
                + "  \"announce\": false,\n"
                + "  \"enable_query\": true,\n"
                + "  \"language\": \"en-US\",\n"
                + "  \"max_players\": 32,\n"
                + "  \"name\": \"News RP Local Host\",\n"
                + "  \"network\": {\n"
                + "    \"bind\": \"\",\n"
                + "    \"port\": 7777,\n"
                + "    \"use_lan_mode\": false\n"
                + "  },\n"
                + "  \"password\": \"\",\n"
                + "  \"pawn\": {\n"
                + "    \"legacy_plugins\": [],\n"
                + "    \"main_scripts\": [],\n"
                + "    \"side_scripts\": []\n"
                + "  },\n"
                + "  \"rcon\": {\n"
                + "    \"enable\": false,\n"
                + "    \"password\": \"changeme-local\"\n"
                + "  },\n"
                + "  \"website\": \"localhost\"\n"
                + "}\n";
    }

    private static String buildTermuxStartScript() {
        return "#!/data/data/com.termux/files/usr/bin/bash\n"
                + "set -u\n"
                + "HOST_ROOT=\"$HOME/storage/downloads/" + SHARED_ROOT_DIR_NAME + "\"\n"
                + "SERVER_DIR=\"$HOST_ROOT/" + SERVER_DIR_NAME + "\"\n"
                + "BIN_DIR=\"$HOST_ROOT/" + BIN_DIR_NAME + "\"\n"
                + "LOG_DIR=\"$HOST_ROOT/" + LOGS_DIR_NAME + "\"\n"
                + "mkdir -p \"$LOG_DIR\"\n"
                + "cd \"$SERVER_DIR\" || exit 1\n"
                + "chmod +x \"$SERVER_DIR\"/samp* \"$SERVER_DIR/" + COMPONENTS_DIR_NAME + "\"/*.so 2>/dev/null || true\n"
                + "chmod +x \"$BIN_DIR\"/* 2>/dev/null || true\n"
                + "echo \"News RP Host: starting local host in " + getLoopbackAddress() + "\"\n"
                + "if [ -x \"$SERVER_DIR/samp-server\" ]; then\n"
                + "  exec \"$SERVER_DIR/samp-server\"\n"
                + "fi\n"
                + "if [ -x \"$BIN_DIR/samp-server\" ]; then\n"
                + "  if command -v box86 >/dev/null 2>&1; then\n"
                + "    exec box86 \"$BIN_DIR/samp-server\"\n"
                + "  fi\n"
                + "  echo \"Found x86 samp-server, but box86 is not installed in Termux.\"\n"
                + "  exit 1\n"
                + "fi\n"
                + "if [ -x \"$BIN_DIR/samp03svr-arm\" ]; then\n"
                + "  exec \"$BIN_DIR/samp03svr-arm\"\n"
                + "fi\n"
                + "if [ -x \"$BIN_DIR/samp03svr\" ]; then\n"
                + "  if command -v box86 >/dev/null 2>&1; then\n"
                + "    exec box86 \"$BIN_DIR/samp03svr\"\n"
                + "  fi\n"
                + "  echo \"Found x86 samp03svr, but box86 is not installed in Termux.\"\n"
                + "  exit 1\n"
                + "fi\n"
                + "echo \"No server binary found in $SERVER_DIR or $BIN_DIR.\"\n"
                + "echo \"Place a compatible binary and try again.\"\n"
                + "echo \"Accepted: server/samp-server, bin/samp03svr-arm, bin/samp-server, bin/samp03svr\"\n"
                + "exit 1\n";
    }

    private static String buildRemoteAccessGuide(File rootDir) {
        String basePath = rootDir == null ? "/sdcard/Download/" + SHARED_ROOT_DIR_NAME : rootDir.getAbsolutePath();
        String lanIp = getBestLanAddress();
        String lanAddress = TextUtils.isEmpty(lanIp)
                ? "(connect device to Wi-Fi or hotspot to get a local IP)"
                : lanIp + ":" + LOCAL_PORT;

        return "How to let others join your local host\n"
                + "\n"
                + "1. Same device:\n"
                + "   " + getLoopbackAddress() + "\n"
                + "\n"
                + "2. Same Wi-Fi or hotspot:\n"
                + "   " + lanAddress + "\n"
                + "   Anyone on the same Wi-Fi can connect directly to this IP.\n"
                + "\n"
                + "3. Internet access without static IP:\n"
                + "   In launcher, open Host > Remote access.\n"
                + "   On ARM64 devices, the APK opens Pinggy UDP natively without Termux.\n"
                + "   The public port changes on each new free-tier session.\n"
                + "   Termux fallback if needed:\n"
                + "   pkg update\n"
                + "   pkg install nodejs-lts\n"
                + "   npm install -g pinggy\n"
                + "   pinggy --type udp -l " + LOCAL_PORT + "\n"
                + "   Launcher-generated script:\n"
                + "   " + getSharedPinggyScriptPath() + "\n"
                + "\n"
                + "4. Internet via your router:\n"
                + "   Open/forward UDP " + LOCAL_PORT + " to your phone LAN IP and share your public IP.\n"
                + "\n"
                + "Host folder:\n"
                + basePath + "\n";
    }

    private static String buildPinggyUdpScript() {
        return "#!/data/data/com.termux/files/usr/bin/bash\n"
                + "set -u\n"
                + "PORT=\"" + LOCAL_PORT + "\"\n"
                + "if ! command -v node >/dev/null 2>&1; then\n"
                + "  echo \"Node.js not found. Run: pkg update && pkg install nodejs-lts\"\n"
                + "  exit 1\n"
                + "fi\n"
                + "if ! command -v npm >/dev/null 2>&1; then\n"
                + "  echo \"npm not found. Run: pkg install nodejs-lts\"\n"
                + "  exit 1\n"
                + "fi\n"
                + "if ! command -v pinggy >/dev/null 2>&1; then\n"
                + "  echo \"Pinggy CLI not found. Installing via npm...\"\n"
                + "  npm install -g pinggy || exit 1\n"
                + "fi\n"
                + "echo \"Opening UDP tunnel for localhost:$PORT\"\n"
                + "exec pinggy --type udp -l \"$PORT\"\n";
    }

    private static void migrateGeneratedServerCfg(File serverCfg) {
        if (serverCfg == null || !serverCfg.exists() || !serverCfg.isFile()) {
            return;
        }

        String content = readText(serverCfg);
        if (TextUtils.isEmpty(content)) {
            return;
        }

        if (content.contains("hostname Xyron Local Host")) {
            String migrated = content
                    .replace("hostname Xyron Local Host", "hostname News RP Local Host")
                    .replace("lanmode 1", "lanmode 0")
                    .replace("announce 1", "announce 0");
            if (!migrated.contains("announce 0")) {
                migrated = migrated.trim() + "\nannounce 0\n";
            }
            if (!migrated.equals(content)) {
                writeText(serverCfg, migrated);
            }
        }
    }

    private static void migrateGeneratedOmpConfig(File configFile) {
        if (configFile == null || !configFile.exists() || !configFile.isFile()) {
            return;
        }

        try {
            JSONObject root = parseExistingConfig(configFile);
            String name = root.optString("name");
            if (!"Xyron Local Host".equals(name) && !"News RP Local Host".equals(name)) {
                return;
            }

            root.put("name", "News RP Local Host");
            root.put("announce", false);
            root.put("enable_query", true);

            JSONObject network = root.optJSONObject("network");
            if (network == null) {
                network = new JSONObject();
                root.put("network", network);
            }

            network.put("port", LOCAL_PORT);
            network.put("use_lan_mode", false);
            writeText(configFile, root.toString(2) + "\n");
        } catch (Exception ignored) {
        }
    }

    private static void appendSingleFileSummary(StringBuilder summary, String label, File file) {
        summary.append(label).append(": ");
        if (file == null || !file.exists() || !file.isFile()) {
            summary.append("ausente\n");
            return;
        }
        summary.append(formatSize(file.length())).append("  |  ");
        summary.append(file.getName()).append("\n");
    }

    private static void appendDirectorySummary(StringBuilder summary, String label, File dir) {
        List<File> files = listVisibleFiles(dir);
        summary.append(label).append(" (").append(files.size()).append(")\n");
        if (files.isEmpty()) {
            summary.append("- empty\n\n");
            return;
        }

        int visibleCount = Math.min(files.size(), 6);
        for (int i = 0; i < visibleCount; i++) {
            File file = files.get(i);
            summary.append("- ").append(file.getName());
            if (file.isFile()) {
                summary.append("  |  ").append(formatSize(file.length()));
            }
            summary.append("\n");
        }
        if (files.size() > visibleCount) {
            summary.append("- +").append(files.size() - visibleCount).append(" file(s)\n");
        }
        summary.append("\n");
    }

    private static List<File> listVisibleFiles(File dir) {
        ArrayList<File> result = new ArrayList<>();
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            return result;
        }

        File[] children = dir.listFiles();
        if (children == null) {
            return result;
        }

        for (File child : children) {
            if (child == null || isPlaceholderFile(child)) {
                continue;
            }
            result.add(child);
        }
        Collections.sort(result, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private static boolean isPlaceholderFile(File file) {
        if (file == null) {
            return false;
        }
        String name = file.getName();
        return README_FILE_NAME.equalsIgnoreCase(name)
                || PLACEHOLDER_FILE_NAME.equalsIgnoreCase(name)
                || TERMUX_README_FILE_NAME.equalsIgnoreCase(name);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024f);
        }
        return String.format(Locale.US, "%.1f MB", bytes / 1024f / 1024f);
    }

    private static boolean updateServerCfgGamemode(String gameModeName) {
        File serverCfg = getSharedServerCfgFile();
        if (serverCfg == null) {
            return false;
        }

        ArrayList<String> lines = readLines(serverCfg);
        if (lines.isEmpty()) {
            lines.add("echo Executing Server Config...");
        }

        boolean replaced = false;
        boolean announceSet = false;
        boolean lanModeSet = false;
        boolean querySet = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String normalized = line == null ? "" : line.trim().toLowerCase(Locale.US);
            if (normalized.startsWith("gamemode0 ")) {
                lines.set(i, "gamemode0 " + gameModeName + " 1");
                replaced = true;
            } else if (normalized.startsWith("announce ")) {
                lines.set(i, "announce 0");
                announceSet = true;
            } else if (normalized.startsWith("lanmode ")) {
                lines.set(i, "lanmode 0");
                lanModeSet = true;
            } else if (normalized.startsWith("query ")) {
                lines.set(i, "query 1");
                querySet = true;
            }
        }
        if (!replaced) {
            lines.add("gamemode0 " + gameModeName + " 1");
        }
        if (!announceSet) {
            lines.add("announce 0");
        }
        if (!lanModeSet) {
            lines.add("lanmode 0");
        }
        if (!querySet) {
            lines.add("query 1");
        }

        StringBuilder content = new StringBuilder();
        for (String line : lines) {
            content.append(line == null ? "" : line).append("\n");
        }
        return writeText(serverCfg, content.toString());
    }

    private static boolean updateOmpConfigGamemode(String gameModeName) {
        File configFile = getSharedOmpConfigFile();
        if (configFile == null) {
            return false;
        }

        try {
            JSONObject root = parseExistingConfig(configFile);
            root.put("announce", false);
            root.put("enable_query", true);
            root.put("max_players", 32);
            root.put("name", "News RP Local Host");

            JSONObject network = root.optJSONObject("network");
            if (network == null) {
                network = new JSONObject();
                root.put("network", network);
            }
            network.put("bind", "");
            network.put("port", LOCAL_PORT);
            network.put("use_lan_mode", false);

            JSONObject pawn = root.optJSONObject("pawn");
            if (pawn == null) {
                pawn = new JSONObject();
                root.put("pawn", pawn);
            }

            JSONArray mainScripts = new JSONArray();
            mainScripts.put(gameModeName);
            pawn.put("main_scripts", mainScripts);

            if (!pawn.has("side_scripts")) {
                pawn.put("side_scripts", new JSONArray());
            }
            if (!pawn.has("legacy_plugins")) {
                pawn.put("legacy_plugins", new JSONArray());
            }

            return writeText(configFile, root.toString(2) + "\n");
        } catch (Exception ignored) {
            return false;
        }
    }

    private static JSONObject parseExistingConfig(File configFile) {
        String current = readText(configFile);
        if (TextUtils.isEmpty(current)) {
            return new JSONObject();
        }
        try {
            return new JSONObject(current);
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private static ArrayList<String> readLines(File file) {
        ArrayList<String> lines = new ArrayList<>();
        if (file == null || !file.exists() || !file.isFile()) {
            return lines;
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } catch (Exception ignored) {
            lines.clear();
        }
        return lines;
    }

    private static String readText(File file) {
        StringBuilder content = new StringBuilder();
        List<String> lines = readLines(file);
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                content.append('\n');
            }
            content.append(lines.get(i));
        }
        return content.toString();
    }

    public static final class HostState {
        public final boolean workspacePrepared;
        public final boolean embeddedEngineAvailable;
        public final boolean loopbackSaved;
        public final boolean loopbackSelected;
        public final String workspacePath;
        public final String loopbackAddress;

        HostState(boolean workspacePrepared,
                  boolean embeddedEngineAvailable,
                  boolean loopbackSaved,
                  boolean loopbackSelected,
                  String workspacePath,
                  String loopbackAddress) {
            this.workspacePrepared = workspacePrepared;
            this.embeddedEngineAvailable = embeddedEngineAvailable;
            this.loopbackSaved = loopbackSaved;
            this.loopbackSelected = loopbackSelected;
            this.workspacePath = workspacePath == null ? "" : workspacePath;
            this.loopbackAddress = loopbackAddress == null ? "" : loopbackAddress;
        }
    }
}
