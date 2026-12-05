package com.tam1012.accessfix;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Chọn ứng dụng đi thẳng (không qua AccessFix). Dành cho app ngân hàng và các app
 * không thích khi có VPN đang bật.
 */
public class AppsBypassActivity extends Activity {

    private static final class Item {
        String label;
        String pkg;
        Drawable icon;
    }

    private LinearLayout list;
    private ProgressBar progress;
    private TextView tvEmpty;
    private TextView tvRestartHint;
    private Set<String> bypass;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_apps);
        list = findViewById(R.id.layout_apps);
        progress = findViewById(R.id.progress);
        tvEmpty = findViewById(R.id.tv_empty);
        tvRestartHint = findViewById(R.id.tv_restart_hint);
        bypass = Prefs.bypassApps(this);
        updateRestartHint();
        new Thread(this::loadApps, "AccessFix-apps").start();
    }

    private void updateRestartHint() {
        VpnTunnelService svc = VpnTunnelService.running();
        tvRestartHint.setVisibility(svc != null ? View.VISIBLE : View.GONE);
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(launcher, 0);
        List<Item> items = new ArrayList<>();
        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null || getPackageName().equals(ri.activityInfo.packageName)) {
                continue;
            }
            Item item = new Item();
            item.label = ri.loadLabel(pm).toString();
            item.pkg = ri.activityInfo.packageName;
            item.icon = ri.loadIcon(pm);
            items.add(item);
        }
        final Collator collator = Collator.getInstance();
        items.sort(Comparator.comparing((Item i) -> i.label, collator));
        runOnUiThread(() -> render(items));
    }

    private void render(List<Item> items) {
        progress.setVisibility(View.GONE);
        tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (Item item : items) {
            View row = inflater.inflate(R.layout.item_app, list, false);
            ((ImageView) row.findViewById(R.id.iv_icon)).setImageDrawable(item.icon);
            ((TextView) row.findViewById(R.id.tv_label)).setText(item.label);
            ((TextView) row.findViewById(R.id.tv_pkg)).setText(item.pkg);
            CheckBox cb = row.findViewById(R.id.cb_bypass);
            cb.setChecked(bypass.contains(item.pkg));
            cb.setOnCheckedChangeListener((buttonView, checked) -> {
                if (checked) {
                    bypass.add(item.pkg);
                } else {
                    bypass.remove(item.pkg);
                }
                Prefs.saveBypassApps(this, bypass);
            });
            list.addView(row);
        }
    }
}
