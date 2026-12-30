package com.cloudtune.musichub;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Transparent OAuth 2.0 redirect receiver for Google Drive Android PKCE login.
 * Handles reversed Client ID custom scheme callback (com.googleusercontent.apps.<prefix>:/oauth2redirect),
 * completes PKCE token exchange, then returns to MainActivity with FLAG_ACTIVITY_CLEAR_TOP | FLAG_ACTIVITY_SINGLE_TOP
 * to automatically dismiss Chrome Custom Tabs and refresh the signed-in UI immediately.
 */
public class OAuthCallbackActivity extends Activity {

    private boolean handling = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildMinimalLoadingView();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void buildMinimalLoadingView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x99080A10);

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        int padH = UiKit.dp(this, 20);
        int padV = UiKit.dp(this, 14);
        pill.setPadding(padH, padV, padH, padV);
        pill.setBackground(UiKit.roundedBg(0xF4161B29, UiKit.dp(this, 20), 0x2AFFFFFF, UiKit.dp(this, 1)));

        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminate(true);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(UiKit.dp(this, 22), UiKit.dp(this, 22));
        pbLp.rightMargin = UiKit.dp(this, 12);
        pill.addView(pb, pbLp);

        TextView tv = new TextView(this);
        tv.setText("正在完成 Google Drive 授权...");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        pill.addView(tv);

        root.addView(pill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(root);
    }

    private void handleIntent(Intent intent) {
        if (handling) return;
        Uri data = intent != null ? intent.getData() : null;
        if (data == null) {
            returnToMainActivity(false, "");
            return;
        }
        handling = true;
        GoogleDriveClient.handleOAuthRedirect(getApplicationContext(), data, new GoogleDriveClient.OAuthCompletionCallback() {
            @Override
            public void onFinished(boolean success, String emailOrError) {
                returnToMainActivity(success, emailOrError);
            }
        });
    }

    private void returnToMainActivity(boolean success, String emailOrError) {
        try {
            Intent back = new Intent(OAuthCallbackActivity.this, MainActivity.class);
            back.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            back.putExtra(MainActivity.EXTRA_OAUTH_DONE, true);
            back.putExtra(MainActivity.EXTRA_OAUTH_OK, success);
            back.putExtra(MainActivity.EXTRA_OAUTH_MSG, emailOrError == null ? "" : emailOrError);
            startActivity(back);
        } catch (Throwable ignored) {
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
