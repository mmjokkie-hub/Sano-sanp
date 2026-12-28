package com.xyron.game.launcher.adapters;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.RecyclerView;

import com.xyron.game.R;
import com.xyron.game.launcher.util.ButtonAnimator;

import org.w3c.dom.Text;

import java.util.ArrayList;

public class FaqAdapter extends RecyclerView.Adapter<FaqAdapter.ViewHolder> {

    private Activity mActivity;

    private ArrayList<String> mItemsMain = new ArrayList<>();
    private ArrayList<String> mItemsInfo = new ArrayList<>();

    private AlertDialog.Builder builder;

    public FaqAdapter(Activity activity)
    {
        mActivity = activity;

        mItemsMain.add("The server did not respond. Please try again");
        mItemsMain.add("You are banned from this server");
        mItemsMain.add("The server rejected your connection nickname");
        mItemsMain.add("Login screen appeared instead of registration");
        mItemsMain.add("I disagree with an admin decision");

        mItemsInfo.add("Try restarting the launcher and logging in again. If that does not help, contact technical support.");
        mItemsInfo.add("Rejoin the game. If it persists, toggle Wi-Fi or try mobile data. If neither helps, contact us on Discord.");
        mItemsInfo.add("Your nickname does not meet SA-MP rules. It must be 6 to 21 characters long and include '_'.");
        mItemsInfo.add("That nickname is already in use on the server. Change it in the launcher settings and try again.");
        mItemsInfo.add("Open a support ticket on Discord and our team will review it within 48 hours.");

        builder = new AlertDialog.Builder(mActivity);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.faq_item, parent, false);

        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        if(mItemsMain.size() > position)
        {
            holder.mFaqText.setText(mItemsMain.get(position));

            holder.mMain.setOnTouchListener(new ButtonAnimator(mActivity, holder.mMain));
            holder.mMain.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    builder.setMessage(mItemsInfo.get(holder.getAdapterPosition()))
                            .setCancelable(false)
                            .setPositiveButton("Ok", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface dialog, int id) {
                                    dialog.dismiss();
                                }
                            })
                            .setNegativeButton("", null);
                    //Creating dialog box
                    AlertDialog alert = builder.create();
                    //Setting the title manually
                    alert.setTitle(mItemsMain.get(holder.getAdapterPosition()));
                    alert.show();
                }
            });
        }
    }

    @Override
    public int getItemCount() {
        return mItemsMain.size();
    }

    public class ViewHolder extends RecyclerView.ViewHolder
    {
        private View mView;
        public ImageView mMain;
        public TextView mFaqText;

        public ViewHolder(View view) {
            super(view);
            mView = view;
            mMain = view.findViewById(R.id.faq_main);
            mFaqText = view.findViewById(R.id.faq_text);
        }

        public View getView() {
            return mView;
        }
    }
}
