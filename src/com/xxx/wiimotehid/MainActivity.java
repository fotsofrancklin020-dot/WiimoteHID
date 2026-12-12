package com.xxx.wiimotehid;

import android.app.Activity;
import android.os.Bundle;
import android.Manifest;
import android.content.pm.PackageManager;
import android.bluetooth.*;
import android.widget.*;
import android.view.View;
import java.util.concurrent.Executor;

public class MainActivity extends Activity {
    private TextView status;
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private final Executor executor = command -> runOnUiThread(command);

    private final byte[] descriptor = new byte[] {
        (byte)0x05,(byte)0x01,
        (byte)0x09,(byte)0x05,
        (byte)0xA1,(byte)0x01,
        (byte)0x05,(byte)0x09,
        (byte)0x19,(byte)0x01,
        (byte)0x29,(byte)0x08,
        (byte)0x15,(byte)0x00,
        (byte)0x25,(byte)0x01,
        (byte)0x95,(byte)0x08,
        (byte)0x75,(byte)0x01,
        (byte)0x81,(byte)0x02,
        (byte)0x05,(byte)0x01,
        (byte)0x09,(byte)0x30,
        (byte)0x09,(byte)0x31,
        (byte)0x15,(byte)0x81,
        (byte)0x25,(byte)0x7F,
        (byte)0x75,(byte)0x08,
        (byte)0x95,(byte)0x02,
        (byte)0x81,(byte)0x02,
        (byte)0xC0
    };

    private void log(String message) {
        status.append("\n" + message);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24,24,24,24);

        status = new TextView(this);
        status.setText("Wiimote HID — Diagnostic Android\n");
        layout.addView(status);

        Button test = new Button(this);
        test.setText("Tester le profil HID");
        layout.addView(test);
        setContentView(layout);

        test.setOnClickListener(v -> startTest());

        if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                != PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_ADVERTISE"
            }, 10);
        } else {
            startTest();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 10) {
            if (results.length > 0 &&
                results[0] == PackageManager.PERMISSION_GRANTED) {
                startTest();
            } else {
                log("AUTORISATIONS REFUSÉES");
            }
        }
    }

    private void startTest() {
        try {
            adapter = BluetoothAdapter.getDefaultAdapter();

            if (adapter == null) {
                log("ÉCHEC : Bluetooth absent");
                return;
            }

            if (!adapter.isEnabled()) {
                log("Bluetooth désactivé");
                return;
            }

            log("Bluetooth activé");
            log("Demande du profil HID_DEVICE...");

            boolean requested = adapter.getProfileProxy(
                this,
                new BluetoothProfile.ServiceListener() {
                    @Override
                    public void onServiceConnected(int profile,
                            BluetoothProfile proxy) {
                        if (profile != BluetoothProfile.HID_DEVICE) return;

                        hid = (BluetoothHidDevice) proxy;
                        log("PROFIL HID_DEVICE OBTENU");
                        registerHid();
                    }

                    @Override
                    public void onServiceDisconnected(int profile) {
                        hid = null;
                        log("Service HID déconnecté");
                    }
                },
                BluetoothProfile.HID_DEVICE
            );

            log("Demande acceptée : " + requested);

        } catch (SecurityException e) {
            log("PERMISSION : " + e.getMessage());
        } catch (Exception e) {
            log("ERREUR : " + e);
        }
    }

    private void registerHid() {
        try {
            BluetoothHidDeviceAppSdpSettings settings =
                new BluetoothHidDeviceAppSdpSettings(
                    "Wiimote HID Test",
                    "Diagnostic Bluetooth HID",
                    "XXX",
                    (byte)(BluetoothHidDevice.SUBCLASS1_NONE |
                           BluetoothHidDevice.SUBCLASS2_GAMEPAD),
                    descriptor
                );

            boolean accepted = hid.registerApp(
                settings, null, null, executor,
                new BluetoothHidDevice.Callback() {
                    @Override
                    public void onAppStatusChanged(
                            BluetoothDevice device, boolean registered) {
                        log(registered
                            ? "SUCCÈS : application HID enregistrée"
                            : "ÉCHEC : enregistrement HID refusé");
                    }

                    @Override
                    public void onConnectionStateChanged(
                            BluetoothDevice device, int state) {
                        log("État connexion HID : " + state);
                    }
                }
            );

            log("registerApp() accepté : " + accepted);

        } catch (SecurityException e) {
            log("Permission HID : " + e.getMessage());
        } catch (Exception e) {
            log("Erreur inscription : " + e);
        }
    }

    @Override
    protected void onDestroy() {
        if (hid != null) {
            try {
                hid.unregisterApp();
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
            } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
