package com.anland.directinput;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.security.MessageDigest;

/** About screen: version, signature fingerprint, repository and license. */
public class AboutActivity extends Activity {
    private static final String REPO_URL = "https://github.com/miaizhe/DirectInput";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(24), dp(28), dp(24), dp(32));
        scroll.addView(root);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        root.addView(icon, new LinearLayout.LayoutParams(dp(84), dp(84)));

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(10), 0, dp(2));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.about_subtitle);
        subtitle.setTextSize(13);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, 0, 0, dp(18));
        root.addView(subtitle);

        String versionName = "?";
        long versionCode = 0;
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            versionName = info.versionName;
            versionCode = info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
        }

        addInfoRow(root, getString(R.string.about_version),
                versionName + " (" + versionCode + ")");
        addInfoRow(root, getString(R.string.about_package), getPackageName());
        addInfoRow(root, getString(R.string.about_signature), signingSha256());

        TextView desc = new TextView(this);
        desc.setText(R.string.about_description);
        desc.setTextSize(14);
        desc.setLineSpacing(dp(3), 1f);
        desc.setPadding(0, dp(18), 0, dp(10));
        root.addView(desc);

        TextView disclaimerTitle = new TextView(this);
        disclaimerTitle.setText(R.string.disclaimer_heading);
        disclaimerTitle.setTextSize(15);
        disclaimerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        disclaimerTitle.setPadding(0, dp(10), 0, dp(4));
        root.addView(disclaimerTitle);

        TextView disclaimer = new TextView(this);
        disclaimer.setText(R.string.disclaimer_text);
        disclaimer.setTextSize(12);
        disclaimer.setLineSpacing(dp(2), 1f);
        disclaimer.setPadding(dp(10), dp(8), dp(10), dp(8));
        disclaimer.setBackgroundColor(0xFFFFF3E0);
        disclaimer.setTextIsSelectable(true);
        root.addView(disclaimer, new LinearLayout.LayoutParams(-1, -2));

        Button viewDisclaimer = new Button(this);
        viewDisclaimer.setText(R.string.disclaimer_title);
        viewDisclaimer.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.disclaimer_title)
                .setMessage(R.string.disclaimer_text)
                .setPositiveButton(R.string.disclaimer_close, null)
                .show());
        LinearLayout.LayoutParams disclaimerBtnParams = new LinearLayout.LayoutParams(-1, -2);
        disclaimerBtnParams.topMargin = dp(8);
        root.addView(viewDisclaimer, disclaimerBtnParams);

        TextView repoLabel = new TextView(this);
        repoLabel.setText(R.string.about_repo);
        repoLabel.setTextSize(13);
        repoLabel.setPadding(0, dp(6), 0, dp(2));
        root.addView(repoLabel);

        TextView repo = new TextView(this);
        repo.setText(REPO_URL);
        repo.setTextSize(14);
        repo.setTextColor(0xFF1565C0);
        repo.setMovementMethod(LinkMovementMethod.getInstance());
        repo.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)));
            } catch (Exception ignored) {
            }
        });
        root.addView(repo);

        TextView license = new TextView(this);
        license.setText(R.string.about_license);
        license.setTextSize(12);
        license.setTextColor(0xFF666666);
        license.setLineSpacing(dp(2), 1f);
        license.setPadding(0, dp(16), 0, 0);
        root.addView(license);

        Button back = new Button(this);
        back.setText(R.string.mapping_done);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(-1, -2);
        backParams.topMargin = dp(18);
        root.addView(back, backParams);
        return root;
    }

    private void addInfoRow(LinearLayout parent, String key, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));
        TextView k = new TextView(this);
        k.setText(key + "：");
        k.setTextSize(13);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        k.setLayoutParams(new LinearLayout.LayoutParams(dp(76), -2));
        row.addView(k);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(13);
        v.setTextIsSelectable(true);
        row.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private String signingSha256() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(
                    getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.signingInfo == null)
                return "未知";
            Signature[] signatures = info.signingInfo.getApkContentsSigners();
            if (signatures == null || signatures.length == 0)
                return "未知";
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(signatures[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                if (sb.length() > 0)
                    sb.append(':');
                sb.append(String.format("%02X", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "未知";
        }
    }
}
