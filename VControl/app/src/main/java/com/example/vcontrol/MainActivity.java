package com.example.vcontrol;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.math.BigInteger;
import java.util.*;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice host;
    private boolean binding, registered;
    private long next;
    private int step; // 每次按键发送的音量键次数，Windows 上 1 次 = 2%
    private TextView status;
    private SharedPreferences prefs;

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override public void onAppStatusChanged(BluetoothDevice d, boolean ok) {
            registered = ok;
            if (!ok) { host = null; status.setText("蓝牙服务未启动"); return; }
            status.setText("未连接电脑");
            String last = prefs.getString("host", null);
            if (last != null) hid.connect(adapter.getRemoteDevice(last));
        }
        @Override public void onConnectionStateChanged(BluetoothDevice d, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = d;
                prefs.edit().putString("host", d.getAddress()).apply();
                status.setText("已连接：" + d.getName());
            } else if (state == BluetoothProfile.STATE_CONNECTING) {
                status.setText("正在连接…");
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (d.equals(host)) host = null;
                if (host == null) status.setText("未连接电脑");
            }
        }
        @Override public void onGetReport(BluetoothDevice d, byte type, byte id, int size) {
            hid.replyReport(d, type, id, new byte[]{0});
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getPreferences(MODE_PRIVATE);
        step = prefs.getInt("step", 1);
        adapter = getSystemService(BluetoothManager.class).getAdapter();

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
        button(root, "首次配对：让电脑发现手机", () -> {
            if (ready()) startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE));
        });
        button(root, "连接已配对的电脑", this::choose);
        text(root, "保持本界面打开，按手机音量键即可控制电脑音量", 14);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        askPermission();
    }

    private void askPermission() {
        requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE}, 1);
    }

    @Override protected void onResume() { super.onResume(); start(); }

    private boolean ready() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            status.setText("请允许“附近的设备”权限");
            return false;
        }
        if (adapter == null || !adapter.isEnabled()) { status.setText("请打开手机蓝牙"); return false; }
        return true;
    }

    private void start() {
        if (!ready()) return;
        if (hid != null) { if (!registered) register(); return; }
        if (binding) return;
        binding = adapter.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                hid = (BluetoothHidDevice) proxy;
                register();
            }
            public void onServiceDisconnected(int profile) {
                hid = null; host = null; registered = false; binding = false;
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!binding) status.setText("此手机不支持蓝牙键盘功能");
    }

    private void register() {
        // HID 描述符：消费类控制，bit0 = 音量加，bit1 = 音量减
        byte[] desc = new BigInteger("050C0901A1018501150025017501950209E909EA810295068101C0", 16).toByteArray();
        hid.registerApp(new BluetoothHidDeviceAppSdpSettings("VControl", "Volume remote", "VControl",
                BluetoothHidDevice.SUBCLASS1_KEYBOARD, desc), null, null, getMainExecutor(), callback);
    }

    private void choose() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            askPermission();
            return;
        }
        if (!ready() || !registered) { start(); return; }
        List<BluetoothDevice> list = new ArrayList<>(adapter.getBondedDevices());
        String[] names = list.stream().map(d -> String.valueOf(d.getName())).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("选择电脑")
                .setItems(names, (d, i) -> { if (hid != null) hid.connect(list.get(i)); }).show();
    }

    private static boolean isVolume(int code) {
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN;
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (!isVolume(code) || host == null) return super.onKeyDown(code, e);
        if (e.getRepeatCount() > 0) return true;
        int bit = code == KeyEvent.KEYCODE_VOLUME_UP ? 1 : 2;
        long t = Math.max(SystemClock.uptimeMillis(), next);
        for (int i = 0; i < step; i++, t += 40) {
            handler.postAtTime(() -> send(bit), t);
            handler.postAtTime(() -> send(0), t + 20);
        }
        next = t;
        return true;
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        return (isVolume(code) && host != null) || super.onKeyUp(code, e);
    }

    private void send(int v) {
        if (host != null && hid != null) hid.sendReport(host, 1, new byte[]{(byte) v});
    }

    @Override protected void onDestroy() {
        if (hid != null) {
            hid.unregisterApp();
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
        }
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

    private void button(LinearLayout root, String s, Runnable r) {
        Button v = new Button(this);
        v.setText(s);
        v.setOnClickListener(x -> r.run());
        root.addView(v, new LinearLayout.LayoutParams(-1, -2));
    }
}
