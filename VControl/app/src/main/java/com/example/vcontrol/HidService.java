package com.example.vcontrol;

import android.app.*;
import android.bluetooth.*;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.*;
import java.math.BigInteger;
import java.util.List;
import java.util.function.Consumer;

/** 前台服务：退到后台时保持蓝牙键盘的注册和连接 */
public class HidService extends Service {
    static HidService self;
    static Consumer<String> ui;
    static String status = "未连接电脑";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice host;
    private SharedPreferences prefs;
    private boolean binding, registered;
    private long next;

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override public void onAppStatusChanged(BluetoothDevice d, boolean ok) {
            registered = ok;
            if (!ok) { host = null; show("蓝牙服务已停止，重新打开 VControl 恢复"); return; }
            show("未连接电脑");
            connectLast();
        }
        @Override public void onConnectionStateChanged(BluetoothDevice d, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = d;
                prefs.edit().putString("host", d.getAddress()).apply();
                show("已连接：" + d.getName());
            } else if (state == BluetoothProfile.STATE_CONNECTING) {
                show("正在连接…");
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (d.equals(host)) host = null;
                if (host == null) show("未连接电脑");
            }
        }
        @Override public void onGetReport(BluetoothDevice d, byte type, byte id, int size) {
            if (hid != null) hid.replyReport(d, type, id, new byte[]{0});
        }
    };

    @Override public void onCreate() {
        self = this;
        prefs = getSharedPreferences("v", MODE_PRIVATE);
        adapter = getSystemService(BluetoothManager.class).getAdapter();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("link", "连接状态", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        startForeground(1, notification());
        resume();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    // 每次回到前台都会执行：缺什么补什么
    private void resume() {
        if (adapter == null || !adapter.isEnabled()) { show("请打开手机蓝牙"); return; }
        if (hid == null) { bindProxy(); return; }
        if (!registered) { register(); return; }
        List<BluetoothDevice> list = hid.getConnectedDevices();
        host = list.isEmpty() ? null : list.get(0);
        if (host != null) {
            show("已连接：" + host.getName());
        } else if (!connectLast()) {
            // 连接请求被拒绝时，重新注册键盘
            hid.unregisterApp();
            registered = false;
            handler.postDelayed(this::register, 500);
        }
    }

    private void bindProxy() {
        if (binding) return;
        binding = adapter.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                hid = (BluetoothHidDevice) proxy;
                register();
            }
            public void onServiceDisconnected(int profile) {
                hid = null; host = null; registered = false; binding = false;
                show("蓝牙已断开，重新打开 VControl 恢复");
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!binding) show("此手机不支持蓝牙键盘功能");
    }

    private void register() {
        if (hid == null) return;
        // HID 描述符：消费类控制，bit0 = 音量加，bit1 = 音量减，bit2 = 静音切换
        byte[] desc = new BigInteger("050C0901A1018501150025017501950309E909EA09E2810295058101C0", 16).toByteArray();
        if (!hid.registerApp(new BluetoothHidDeviceAppSdpSettings("VControl", "Volume remote", "VControl",
                BluetoothHidDevice.SUBCLASS1_KEYBOARD, desc), null, null, getMainExecutor(), callback)) {
            show("启动失败，请重开手机蓝牙后再打开 VControl");
        }
    }

    private boolean connectLast() {
        String address = prefs.getString("host", null);
        if (address == null || hid == null) return true;
        BluetoothDevice d = adapter.getRemoteDevice(address);
        return hid.getConnectionState(d) != BluetoothProfile.STATE_DISCONNECTED || hid.connect(d);
    }

    boolean ready() { return hid != null && registered; }
    boolean connected() { return hid != null && host != null; }
    void connect(BluetoothDevice d) { if (ready()) hid.connect(d); }

    void press(int bit, int times) {
        long t = Math.max(SystemClock.uptimeMillis(), next);
        for (int i = 0; i < times; i++, t += 40) {
            handler.postAtTime(() -> send(bit), t);
            handler.postAtTime(() -> send(0), t + 20);
        }
        next = t;
    }

    // HID 的静音键只能来回切换。先按一次音量加、减（Windows 会因此解除静音，音量不变），
    // 需要静音时再切换一次，这样两个按钮的结果都是确定的
    void setMute(boolean mute) {
        press(1, 1);
        press(2, 1);
        if (mute) press(4, 1);
    }

    private void send(int v) {
        if (connected()) hid.sendReport(host, 1, new byte[]{(byte) v});
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "link")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle("VControl").setContentText(status)
                .setContentIntent(open).setOngoing(true).build();
    }

    private void show(String s) {
        if (self != this) return;
        status = s;
        if (ui != null) ui.accept(s);
        getSystemService(NotificationManager.class).notify(1, notification());
    }

    @Override public void onDestroy() {
        self = null;
        handler.removeCallbacksAndMessages(null);
        if (hid != null) {
            hid.unregisterApp();
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
            hid = null;
        }
        status = "未连接电脑";
    }
}
