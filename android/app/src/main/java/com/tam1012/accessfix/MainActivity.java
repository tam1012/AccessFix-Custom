package com.tam1012.accessfix;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.tam1012.accessfix.core.DomainRules;
import com.tam1012.accessfix.core.DomainTestResult;
import com.tam1012.accessfix.core.SocksProxy;

import java.util.List;

/** Màn hình chính: công tắc bật/tắt, danh sách trang, chế độ chẻ, chọn ứng dụng đi thẳng. */
public class MainActivity extends Activity {

    private static final int REQ_VPN_PERMISSION = 1001;
    private static final int REQ_NOTIFICATION = 1002;
    private static final int[] MODES = {3, 2, 4};

    private Switch swEnable;
    private TextView tvStatus;
    private TextView tvDetail;
    private TextView tvTotal;
    private TextView tvSplit;
    private TextView tvActive;
    private TextView tvUdp;
    private TextView tvEmpty;
    private Spinner spMode;
    private EditText etDomain;
    private LinearLayout layoutDomains;
    private LinearLayout layoutQuick;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean refreshing;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            if (VpnTunnelService.running() != null) {
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        swEnable = findViewById(R.id.sw_enable);
        tvStatus = findViewById(R.id.tv_status);
        tvDetail = findViewById(R.id.tv_detail);
        tvTotal = findViewById(R.id.tv_total);
        tvSplit = findViewById(R.id.tv_split);
        tvActive = findViewById(R.id.tv_active);
        tvUdp = findViewById(R.id.tv_udp);
        tvEmpty = findViewById(R.id.tv_empty);
        spMode = findViewById(R.id.sp_mode);
        etDomain = findViewById(R.id.et_domain);
        layoutDomains = findViewById(R.id.layout_domains);
        layoutQuick = findViewById(R.id.layout_quick);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATION);
        }

        setupModeSpinner();
        setupQuickButtons();

        findViewById(R.id.btn_add).setOnClickListener(v -> addDomain());
        etDomain.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                addDomain();
                return true;
            }
            return false;
        });
        swEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (refreshing) {
                return;
            }
            if (isChecked) {
                startVpn();
            } else {
                stopVpn();
            }
        });
        findViewById(R.id.btn_apps).setOnClickListener(
                v -> startActivity(new Intent(this, AppsBypassActivity.class)));
        renderDomains();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    // ===== Bật / tắt =====

    private void startVpn() {
        Intent prepare = VpnTunnelService.prepare(this);
        if (prepare != null) {
            try {
                startActivityForResult(prepare, REQ_VPN_PERMISSION);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, R.string.error_vpn_refused, Toast.LENGTH_LONG).show();
                refreshStatus();
            }
        } else {
            onStartApproved();
        }
    }

    private void onStartApproved() {
        startForegroundService(new Intent(this, VpnTunnelService.class).setAction(VpnTunnelService.ACTION_START));
    }

    private void stopVpn() {
        startService(new Intent(this, VpnTunnelService.class).setAction(VpnTunnelService.ACTION_STOP));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN_PERMISSION) {
            if (resultCode == RESULT_OK) {
                onStartApproved();
            } else {
                Toast.makeText(this, R.string.msg_vpn_denied, Toast.LENGTH_LONG).show();
                refreshStatus();
            }
        }
    }

    private void refreshStatus() {
        VpnTunnelService svc = VpnTunnelService.running();
        boolean on = svc != null && svc.isTunnelRunning();
        boolean starting = svc != null && !on;

        refreshing = true;
        swEnable.setChecked(svc != null);
        refreshing = false;

        if (on) {
            SocksProxy p = svc.proxy();
            tvStatus.setText(R.string.status_on);
            tvStatus.setTextColor(getColor(R.color.ok));
            tvDetail.setText(getString(R.string.status_detail_on, modeName(Prefs.splitMode(this)),
                    p.getSplitConnections(), p.getLastHost().isEmpty() ? "-" : p.getLastHost()));
            tvDetail.setTextColor(getColor(R.color.text_muted));
            tvTotal.setText(String.valueOf(p.getTotalConnections()));
            tvSplit.setText(String.valueOf(p.getSplitConnections()));
            tvActive.setText(String.valueOf(p.getActiveConnections()));
            tvUdp.setText(String.valueOf(p.getUdpBlocked()));
        } else {
            tvTotal.setText("0");
            tvSplit.setText("0");
            tvActive.setText("0");
            tvUdp.setText("0");
            String error = VpnTunnelService.lastError();
            if (starting) {
                tvStatus.setText(R.string.status_starting);
                tvStatus.setTextColor(getColor(R.color.accent));
                tvDetail.setText(R.string.status_detail_off);
                tvDetail.setTextColor(getColor(R.color.text_muted));
            } else {
                tvStatus.setText(R.string.status_off);
                tvStatus.setTextColor(getColor(R.color.text_muted));
                if (error.isEmpty()) {
                    tvDetail.setText(R.string.status_detail_off);
                    tvDetail.setTextColor(getColor(R.color.text_muted));
                } else {
                    tvDetail.setText(getString(R.string.status_error, error));
                    tvDetail.setTextColor(getColor(R.color.danger));
                }
            }
        }
    }

    // ===== Chế độ chẻ =====

    private void setupModeSpinner() {
        String[] names = {getString(R.string.mode_3), getString(R.string.mode_2), getString(R.string.mode_4)};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spMode.setAdapter(adapter);
        int current = Prefs.splitMode(this);
        int index = 0;
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i] == current) {
                index = i;
            }
        }
        spMode.setSelection(index);
        spMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                int mode = MODES[position];
                if (mode != Prefs.splitMode(MainActivity.this)) {
                    Prefs.saveSplitMode(MainActivity.this, mode);
                    VpnTunnelService svc = VpnTunnelService.running();
                    if (svc != null) {
                        svc.setSplitMode(mode);
                    }
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // không có gì để làm
            }
        });
    }

    private String modeName(int mode) {
        if (mode == 2) {
            return "2";
        }
        if (mode == 4) {
            return "4";
        }
        return "3";
    }

    // ===== Danh sách trang =====

    private void applyRules() {
        App.get().rules.setRules(Prefs.enabledDomains(this));
    }

    private void renderDomains() {
        List<Prefs.Entry> entries = Prefs.domains(this);
        layoutDomains.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        tvEmpty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        for (Prefs.Entry e : entries) {
            View row = inflater.inflate(R.layout.item_domain, layoutDomains, false);
            ((TextView) row.findViewById(R.id.tv_name)).setText(e.domain);
            ((TextView) row.findViewById(R.id.tv_group)).setText(e.group);
            Switch sw = row.findViewById(R.id.sw_on);
            sw.setChecked(e.enabled);
            sw.setOnCheckedChangeListener((buttonView, checked) -> {
                e.enabled = checked;
                Prefs.saveDomains(this, entries);
                applyRules();
            });
            Button btnTest = row.findViewById(R.id.btn_test);
            btnTest.setOnClickListener(v -> testDomain(e.domain, btnTest));
            row.findViewById(R.id.btn_delete).setOnClickListener(v -> confirmDelete(e));
            layoutDomains.addView(row);
        }
    }

    private void addDomain() {
        String norm = DomainRules.normalize(etDomain.getText().toString());
        if (norm == null) {
            Toast.makeText(this, R.string.msg_invalid_domain, Toast.LENGTH_LONG).show();
            return;
        }
        List<Prefs.Entry> entries = Prefs.domains(this);
        for (Prefs.Entry e : entries) {
            if (e.domain.equals(norm)) {
                Toast.makeText(this, R.string.msg_domain_exists, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        entries.add(new Prefs.Entry(norm, true, getString(R.string.group_custom)));
        Prefs.saveDomains(this, entries);
        applyRules();
        etDomain.setText("");
        renderDomains();
        Toast.makeText(this, getString(R.string.msg_added, norm), Toast.LENGTH_SHORT).show();
    }

    private void setupQuickButtons() {
        for (Object[] preset : Prefs.QUICK_PRESETS) {
            Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
            b.setText((String) preset[0]);
            b.setTextColor(getColor(R.color.accent));
            b.setOnClickListener(v -> addPreset(preset));
            layoutQuick.addView(b);
        }
    }

    private void addPreset(Object[] preset) {
        List<Prefs.Entry> entries = Prefs.domains(this);
        int added = 0;
        for (int i = 2; i < preset.length; i++) {
            String norm = DomainRules.normalize((String) preset[i]);
            if (norm == null) {
                continue;
            }
            boolean exists = false;
            for (Prefs.Entry e : entries) {
                if (e.domain.equals(norm)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                entries.add(new Prefs.Entry(norm, true, (String) preset[1]));
                added++;
            }
        }
        if (added == 0) {
            Toast.makeText(this, R.string.msg_preset_exists, Toast.LENGTH_SHORT).show();
            return;
        }
        Prefs.saveDomains(this, entries);
        applyRules();
        renderDomains();
        Toast.makeText(this, getString(R.string.msg_preset_added, added), Toast.LENGTH_SHORT).show();
    }

    private void confirmDelete(Prefs.Entry entry) {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.msg_delete_domain, entry.domain))
                .setPositiveButton(R.string.btn_delete, (dialog, which) -> {
                    List<Prefs.Entry> entries = Prefs.domains(this);
                    entries.removeIf(e -> e.domain.equals(entry.domain));
                    Prefs.saveDomains(this, entries);
                    applyRules();
                    renderDomains();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void testDomain(String domain, Button button) {
        button.setEnabled(false);
        Toast.makeText(this, getString(R.string.msg_testing, domain), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            VpnTunnelService svc = VpnTunnelService.running();
            SocksProxy p = (svc != null && svc.isTunnelRunning()) ? svc.proxy()
                    : new SocksProxy(App.get().rules, App.get().resolver, App.get().protector());
            DomainTestResult r = p.testDomain(domain, Prefs.splitMode(this));
            handler.post(() -> {
                button.setEnabled(true);
                Toast.makeText(this, domain + ": " + r.message, Toast.LENGTH_LONG).show();
            });
        }, "AccessFix-test").start();
    }
}
