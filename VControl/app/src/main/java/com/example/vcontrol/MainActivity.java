package com.example.vcontrol;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    private int step; // 每次按键发送的音量键次数，Windows 上 1 次 = 2%
    private TextView status;
    private Button muteButton;
    private static boolean muted; // 本应用最后一次操作的结果，无法读取电脑的实际状态
    private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("v", MODE_PRIVATE);
        step = prefs.getInt("step", 1);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(p, p, p, p);

        status = text(root, "未连接电脑", 18);
        TextView value = text(root, step * 2 + "%", 72);
        text(root, "每按一次音量键的调节量", 14);
        SeekBar bar = new SeekBar(this);
        bar.setMin(1);
        bar.setMax(10);
        bar.setProgress(step);
        bar.setPadding(p, p, p, p);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int n, boolean user) {
                step = n;
                value.setText(n * 2 + "%");
                prefs.edit().putInt("step", n).apply();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        muteButton = button(root, "", () -> mute(!muted));
        showMute();
        button(root, "首次配对：让电脑发现手机", () -> {
            if (!allowed()) { askPermission(); return; }
            start();
            startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE));
        });
        button(root, "连接已配对的电脑", this::choose);
        button(root, "断开并退出", () -> {
            stopService(new Intent(this, HidService.class));
            finishAndRemoveTask();
        });
        text(root, "退到后台仍保持连接。回到本界面后，按手机音量键控制电脑音量", 14);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        askPermission();
    }

    private void mute(boolean on) {
        HidService service = HidService.self;
        if (service == null || !service.connected()) {
            Toast.makeText(this, "请先连接电脑", Toast.LENGTH_SHORT).show();
            return;
        }
        service.setMute(on);
        muted = on;
        showMute();
    }

    private void showMute() {
        muteButton.setText(muted ? "🔇  取消静音音量" : "🔊  静音音量");
    }

    private void askPermission() {
        requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    private boolean allowed() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    @Override protected void onResume() {
        super.onResume();
        HidService.ui = status::setText;
        status.setText(HidService.status);
        start();
    }

    private void start() {
        if (!allowed()) { status.setText("请允许“附近的设备”权限"); return; }
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) { status.setText("请打开手机蓝牙"); return; }
        startForegroundService(new Intent(this, HidService.class));
    }

    private void choose() {
        if (!allowed()) { askPermission(); return; }
        HidService service = HidService.self;
        if (service == null || !service.ready()) { start(); return; }
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        List<BluetoothDevice> list = new ArrayList<>(adapter.getBondedDevices());
        String[] names = list.stream().map(d -> String.valueOf(d.getName())).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("选择电脑")
                .setItems(names, (d, i) -> service.connect(list.get(i))).show();
    }

    private static boolean isVolume(int code) {
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN;
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        HidService service = HidService.self;
        if (!isVolume(code) || service == null || !service.connected()) return super.onKeyDown(code, e);
        if (e.getRepeatCount() == 0) {
            service.press(code == KeyEvent.KEYCODE_VOLUME_UP ? 1 : 2, step);
            muted = false; // 调音量会让 Windows 解除静音
            showMute();
        }
        return true;
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        HidService service = HidService.self;
        return (isVolume(code) && service != null && service.connected()) || super.onKeyUp(code, e);
    }

    @Override protected void onDestroy() {
        HidService.ui = null;
        super.onDestroy();
    }

    private TextView text(LinearLayout root, String s, int sp) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(sp);
        v.setGravity(Gravity.CENTER);
        root.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    private Button button(LinearLayout root, String s, Runnable r) {
        Button v = new Button(this);
        v.setText(s);
        v.setOnClickListener(x -> r.run());
        root.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }
}
