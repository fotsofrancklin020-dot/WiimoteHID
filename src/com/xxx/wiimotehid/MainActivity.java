package com.xxx.wiimotehid;

import android.app.Activity;
import android.os.Bundle;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.bluetooth.*;
import android.widget.*;
import android.view.MotionEvent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import java.util.concurrent.Executor;
import java.util.Arrays;

public class MainActivity extends Activity implements SensorEventListener {
    private TextView status;
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice connectedDevice;
    private boolean registered;
    private boolean profileRequested;
    private boolean syncModeActive;
    private boolean pairingReceiverRegistered;
    private final Handler syncHandler = new Handler(Looper.getMainLooper());
    private final Runnable endSyncWindow = () -> {
        syncModeActive = false;
        log("SYNC : fenêtre de 20 s terminée ; traitement automatique du PIN désactivé");
    };
    private static final int REQUEST_DISCOVERABLE = 11;
    private final Executor executor = command -> runOnUiThread(command);
    private final BroadcastReceiver pairingReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!BluetoothDevice.ACTION_PAIRING_REQUEST.equals(intent.getAction())) return;
            if (!syncModeActive) {
                log("APPARIEMENT IGNORÉ : mode SYNC non activé");
                return;
            }
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (device == null) {
                log("APPARIEMENT : appareil distant absent de la demande");
                return;
            }
            int variant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
            String remoteAddress;
            try {
                remoteAddress = device.getAddress();
            } catch (SecurityException e) {
                log("APPARIEMENT : accès à l’adresse distante refusé par Android");
                return;
            }
            log("DEMANDE APPARIEMENT reçue — variante=" + variant +
                " — appareil=" + maskedAddress(remoteAddress));
            if (variant != BluetoothDevice.PAIRING_VARIANT_PIN) {
                log("PIN WIIMOTE : variante PIN attendue, réponse automatique non tentée");
                return;
            }
            byte[] pin = reversedAddressBytes(remoteAddress);
            if (pin == null) {
                log("PIN WIIMOTE : adresse Bluetooth distante invalide");
                return;
            }
            try {
                boolean accepted = device.setPin(pin);
                log("PIN SYNC calculé depuis l'adresse distante inversée : " +
                    (accepted ? "réponse transmise à Android" : "réponse refusée"));
            } catch (SecurityException e) {
                log("PIN SYNC bloqué par Android : " + e.getMessage());
            } catch (Exception e) {
                log("PIN SYNC erreur : " + e.getClass().getSimpleName());
            }
        }
    };
    private final byte[] buttons = new byte[2];
    private int ledMask;
    private int reportMode = WiiRemoteProtocol.MODE_BUTTONS;
    private SensorManager sensorManager;
    private Sensor accelerometer;
    private final int[] accel = {512, 512, 512};
    private boolean sensorActive;

    private void log(String message) {
        runOnUiThread(() -> {
            if (status != null) status.append("\n" + message);
        });
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 24, 24, 24);

        registerPairingReceiver();
        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);

        status = new TextView(this);
        status.setText("WiimoteHID — Protocole expérimental\nFRANKDEV BUILD\n");
        layout.addView(status);

        Button test = new Button(this);
        test.setText("Enregistrer le profil HID");
        layout.addView(test);

        Button discoverable = new Button(this);
        discoverable.setText("SYNC Wii U — détectable pendant 20 s");
        layout.addView(discoverable);
        discoverable.setOnClickListener(v -> startSyncMode());
        TextView controlsTitle = new TextView(this);
        controlsTitle.setText("\nCommandes Wii Remote — maintenir pour appuyer");
        layout.addView(controlsTitle);
        addControlRow(layout, new String[] {"↑", "↓", "←", "→"},
            new int[] {0x08, 0x04, 0x01, 0x02}, new int[] {0, 0, 0, 0});
        addControlRow(layout, new String[] {"A", "B", "1", "2"},
            new int[] {0x08, 0x04, 0x02, 0x01}, new int[] {1, 1, 1, 1});
        addControlRow(layout, new String[] {"−", "+", "HOME"},
            new int[] {0x10, 0x10, 0x80}, new int[] {1, 0, 1});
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
            if (results.length >= 2 &&
                results[0] == PackageManager.PERMISSION_GRANTED &&
                results[1] == PackageManager.PERMISSION_GRANTED) {
                startTest();
            } else {
                log("AUTORISATIONS BLUETOOTH REFUSÉES");
            }
        }
    }

    private void startTest() {
        if (profileRequested) {
            log("Demande de profil déjà effectuée");
            return;
        }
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

            profileRequested = true;
            log("Bluetooth activé — demande HID_DEVICE");
            boolean requested = adapter.getProfileProxy(
                this,
                new BluetoothProfile.ServiceListener() {
                    @Override
                    public void onServiceConnected(int profile, BluetoothProfile proxy) {
                        if (profile != BluetoothProfile.HID_DEVICE) return;
                        hid = (BluetoothHidDevice) proxy;
                        log("PROFIL HID_DEVICE OBTENU");
                        registerHid();
                    }

                    @Override
                    public void onServiceDisconnected(int profile) {
                        hid = null;
                        registered = false;
                        profileRequested = false;
                        log("Service HID déconnecté");
                    }
                },
                BluetoothProfile.HID_DEVICE
            );
            log("Demande de profil acceptée : " + requested);
            if (!requested) profileRequested = false;
        } catch (SecurityException e) {
            profileRequested = false;
            log("PERMISSION : " + e.getMessage());
        } catch (Exception e) {
            profileRequested = false;
            log("ERREUR : " + e);
        }
    }


    private void startSyncMode() {
        if (hid == null || !registered) {
            log("SYNC IMPOSSIBLE : profil HID non enregistré");
            return;
        }
        try {
            syncHandler.removeCallbacks(endSyncWindow);
            syncModeActive = false;
            if (connectedDevice != null) {
                boolean disconnected = hid.disconnect(connectedDevice);
                log("SYNC : demande de déconnexion HID — " +
                    (disconnected ? "envoyée" : "refusée"));
            }
            Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            intent.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 20);
            log("SYNC : demande de détectabilité Bluetooth pendant 20 s");
            log("En attente : la Wii U doit lancer la recherche depuis son écran SYNC.");
            startActivityForResult(intent, REQUEST_DISCOVERABLE);
        } catch (SecurityException e) {
            log("SYNC : permission Bluetooth refusée — " + e.getMessage());
        } catch (Exception e) {
            log("SYNC : erreur — " + e);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_DISCOVERABLE) return;
        if (resultCode > 0) {
            syncModeActive = true;
            syncHandler.removeCallbacks(endSyncWindow);
            syncHandler.postDelayed(endSyncWindow, resultCode * 1000L);
            log("DÉTECTABILITÉ ACCEPTÉE : durée accordée " + resultCode + " s");
            // Le résultat positif de l'activité système confirme la durée accordée.
            // Ne pas appeler getScanMode() ici : Android 12+ exige BLUETOOTH_SCAN,
            // permission inutile à notre flux HID/détectabilité et non demandée.
            log("Fenêtre de détectabilité accordée : " + resultCode + " s");
            log("La Wii U doit maintenant initier la recherche et la connexion HID.");
            logLocalBluetoothState("APRÈS AUTORISATION SYNC");
        } else {
            syncModeActive = false;
            syncHandler.removeCallbacks(endSyncWindow);
            log("DÉTECTABILITÉ REFUSÉE OU ANNULÉE");
        }
    }

    private void registerPairingReceiver() {
        if (pairingReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(pairingReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(pairingReceiver, filter);
            }
            pairingReceiverRegistered = true;
            log("ÉCOUTE APPARIEMENT Bluetooth activée");
        } catch (Exception e) {
            log("ÉCOUTE APPARIEMENT indisponible : " + e.getClass().getSimpleName());
        }
    }

    private byte[] reversedAddressBytes(String address) {
        if (address == null) return null;
        String[] parts = address.split(":");
        if (parts.length != 6) return null;
        byte[] bytes = new byte[6];
        try {
            for (int i = 0; i < 6; i++) bytes[5 - i] = (byte) Integer.parseInt(parts[i], 16);
            return bytes;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String maskedAddress(String address) {
        if (address == null || address.length() < 8) return "inconnue";
        return "XX:XX:XX:XX:" + address.substring(address.length() - 5);
    }

    private void logLocalBluetoothState(String phase) {
        try {
            if (adapter == null) adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                log(phase + " : adaptateur Bluetooth absent");
                return;
            }

            log("===== DIAGNOSTIC BLUETOOTH LOCAL =====");
            log("PHASE : " + phase);
            log("NOM LOCAL : " + adapter.getName());

            log("CLASSE LOCALE : non exposée par l’API Android publique");

            log("SCAN MODE : non interrogé (permission BLUETOOTH_SCAN volontairement absente)");
            log("======================================");
        } catch (SecurityException e) {
            log("DIAGNOSTIC BLUETOOTH : permission manquante — " + e.getMessage());
        } catch (Exception e) {
            log("DIAGNOSTIC BLUETOOTH : erreur — " + e);
        }
    }

    private void registerHid() {
        if (hid == null || registered) return;
        try {
            byte[] descriptor = WiiRemoteProtocol.createReportDescriptor();
            BluetoothHidDeviceAppSdpSettings settings =
                new BluetoothHidDeviceAppSdpSettings(
                    "WiimoteHID Experimental",
                    "Experimental Wii Remote HID protocol",
                    "FRANKDEV BUILD",
                    (byte)(BluetoothHidDevice.SUBCLASS1_NONE |
                           BluetoothHidDevice.SUBCLASS2_GAMEPAD),
                    descriptor
                );

            for (String line : BluetoothIdentityDiagnostics.inspect(
                    "WiimoteHID Experimental",
                    "Experimental Wii Remote HID protocol",
                    "FRANKDEV BUILD",
                    (byte)(BluetoothHidDevice.SUBCLASS1_NONE |
                           BluetoothHidDevice.SUBCLASS2_GAMEPAD),
                    descriptor, Build.VERSION.SDK_INT)) {
                log(line);
            }

            boolean accepted = hid.registerApp(
                settings, null, null, executor,
                new BluetoothHidDevice.Callback() {
                    @Override
                    public void onAppStatusChanged(
                            BluetoothDevice device, boolean isRegistered) {
                        registered = isRegistered;
                        log(isRegistered
                            ? "HID APP ENREGISTRÉE — protocole expérimental actif"
                            : "ÉCHEC : enregistrement HID refusé");
                    }

                    @Override
                    public void onConnectionStateChanged(
                            BluetoothDevice device, int state) {
                        log("Connexion HID : " + connectionName(state));
                        if (state == BluetoothProfile.STATE_CONNECTED) {
                            connectedDevice = device;
                            startAccelerometer();
                            sendButtonsReport();
                        } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                            connectedDevice = null;
                            stopAccelerometer();
                        }
                    }

                    @Override
                    public void onGetReport(BluetoothDevice device, byte type,
                            byte id, int bufferSize) {
                        if (type != BluetoothHidDevice.REPORT_TYPE_INPUT) {
                            log("GET_REPORT ignoré : type " + type);
                            return;
                        }
                        byte[] payload = WiiRemoteProtocol.emptyInputReport(id & 0xFF);
                        if (payload == null) {
                            log("GET_REPORT : ID inconnu 0x" + hex(id));
                            return;
                        }
                        if (bufferSize >= 0 && payload.length > bufferSize) {
                            payload = Arrays.copyOf(payload, bufferSize);
                        }
                        boolean ok = hid.replyReport(device, type, id, payload);
                        log("GET_REPORT 0x" + hex(id) + " → " +
                            (ok ? "réponse envoyée" : "échec réponse"));
                    }

                    @Override
                    public void onSetReport(BluetoothDevice device, byte type,
                            byte id, byte[] data) {
                        log("SET_REPORT type=" + type + " id=0x" + hex(id) +
                            " data=" + bytesToHex(data));
                        if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT) {
                            handleOutputReport(device, id & 0xFF, data);
                        }
                    }

                    @Override
                    public void onInterruptData(BluetoothDevice device,
                            byte reportId, byte[] data) {
                        log("INTERRUPT_DATA id=0x" + hex(reportId) +
                            " data=" + bytesToHex(data));
                        handleOutputReport(device, reportId & 0xFF, data);
                    }

                    @Override
                    public void onSetProtocol(BluetoothDevice device, byte protocol) {
                        log("SET_PROTOCOL : " + (protocol == 0 ? "BOOT" : "REPORT"));
                    }

                    @Override
                    public void onVirtualCableUnplug(BluetoothDevice device) {
                        log("Virtual cable débranché");
                    }
                }
            );
            log("registerApp() : " + accepted);
        } catch (SecurityException e) {
            log("Permission HID : " + e.getMessage());
        } catch (Exception e) {
            log("Erreur inscription : " + e);
        }
    }

    private void addControlRow(LinearLayout parent, String[] labels,
            int[] masks, int[] bytes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final int mask = masks[i];
            final int index = bytes[i];
            Button key = new Button(this);
            key.setText(labels[i]);
            row.addView(key, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            key.setOnTouchListener((view, event) -> {
                int action = event.getAction();
                if (action == MotionEvent.ACTION_DOWN) {
                    setButton(index, mask, true);
                    return true;
                }
                if (action == MotionEvent.ACTION_UP ||
                    action == MotionEvent.ACTION_CANCEL) {
                    setButton(index, mask, false);
                    return true;
                }
                return true;
            });
        }
        parent.addView(row);
    }

    private void setButton(int index, int mask, boolean pressed) {
        if (pressed) buttons[index] = (byte)(buttons[index] | mask);
        else buttons[index] = (byte)(buttons[index] & ~mask);
        sendButtonsReport();
    }

    private void startAccelerometer() {
        if (sensorManager == null || accelerometer == null || sensorActive) {
            log("ACCÉLÉROMÈTRE indisponible ou déjà actif");
            return;
        }
        sensorActive = sensorManager.registerListener(
            this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        log(sensorActive ? "ACCÉLÉROMÈTRE actif" : "ÉCHEC activation accéléromètre");
    }

    private void stopAccelerometer() {
        if (sensorManager != null && sensorActive) {
            sensorManager.unregisterListener(this, accelerometer);
            sensorActive = false;
            log("ACCÉLÉROMÈTRE arrêté");
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER ||
            event.values == null || event.values.length < 3) return;
        // Android reports m/s² in device coordinates. Map +/-3g to 0..1023.
        final float range = 3.0f * SensorManager.GRAVITY_EARTH;
        for (int i = 0; i < 3; i++) {
            float normalized = Math.max(-1.0f, Math.min(1.0f,
                event.values[i] / range));
            accel[i] = Math.max(0, Math.min(1023,
                Math.round(512.0f + normalized * 511.0f)));
        }
        if (connectedDevice != null && reportMode == WiiRemoteProtocol.MODE_BUTTONS_ACCEL) {
            sendButtonsReport();
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        log("Précision capteur : " + accuracy);
    }

    private void sendButtonsReport() {
        if (connectedDevice == null || hid == null || !registered) return;
        if (reportMode == WiiRemoteProtocol.MODE_BUTTONS_ACCEL) {
            byte[] payload = WiiRemoteProtocol.buttonsAccelerometerReport(
                buttons, accel[0], accel[1], accel[2]);
            sendInputReport(connectedDevice,
                WiiRemoteProtocol.MODE_BUTTONS_ACCEL, payload);
        } else {
            byte[] payload = WiiRemoteProtocol.buttonsReport(buttons);
            sendInputReport(connectedDevice,
                WiiRemoteProtocol.MODE_BUTTONS, payload);
        }
    }

    private void handleOutputReport(BluetoothDevice device,
            int reportId, byte[] data) {
        int expected = WiiRemoteProtocol.outputPayloadLength(reportId);
        if (expected < 0) {
            log("Rapport sortant inconnu : 0x" + Integer.toHexString(reportId));
            return;
        }
        if (data == null || data.length != expected) {
            log("Longueur incorrecte pour 0x" + Integer.toHexString(reportId) +
                " : reçu " + (data == null ? 0 : data.length) +
                ", attendu " + expected);
            return;
        }

        log("Rapport sortant reconnu : 0x" +
            Integer.toHexString(reportId) + " (" + expected + " octets)");

        int commandFlags = data[0] & 0xFF;
        boolean acknowledge = (commandFlags & 0x02) != 0;

        if (reportId == WiiRemoteProtocol.REPORT_OUTPUT_STATUS_REQUEST) {
            byte[] response = WiiRemoteProtocol.statusReport(
                buttons, ledMask, 0, 0, 0xC0);
            sendInputReport(device, WiiRemoteProtocol.REPORT_INPUT_STATUS, response);
            log("STATUS_REQUEST → rapport 0x20 envoyé");
        } else if (reportId == WiiRemoteProtocol.REPORT_OUTPUT_MODE) {
            int requestedMode = data[1] & 0xFF;
            if (requestedMode == WiiRemoteProtocol.MODE_BUTTONS ||
                requestedMode == WiiRemoteProtocol.MODE_BUTTONS_ACCEL) {
                reportMode = requestedMode;
                log("MODE_REQUEST accepté : 0x" + hex(data[1]));
                sendButtonsReport();
            } else {
                log("MODE_REQUEST refusé : ID inconnu 0x" + hex(data[1]));
            }
        } else if (reportId == WiiRemoteProtocol.REPORT_OUTPUT_LEDS) {
            ledMask = commandFlags & 0xF0;
            log("LED command reçue : masque 0x" + hex((byte) ledMask));
        } else if (reportId == WiiRemoteProtocol.REPORT_OUTPUT_RUMBLE) {
            log("Rumble : " + ((commandFlags & 0x01) != 0 ? "ON" : "OFF"));
        }

        if (acknowledge) {
            byte[] ack = WiiRemoteProtocol.acknowledgement(
                buttons, reportId, 0x00);
            sendInputReport(device, WiiRemoteProtocol.REPORT_INPUT_ACK, ack);
            log("ACK 0x22 envoyé pour la commande 0x" +
                Integer.toHexString(reportId));
        }
    }

    private void sendInputReport(BluetoothDevice device, int reportId, byte[] data) {
        if (hid == null || !registered || data == null) return;
        try {
            boolean sent = hid.sendReport(device, reportId, data);
            log("SEND_REPORT 0x" + Integer.toHexString(reportId) +
                " : " + (sent ? "envoyé" : "refusé"));
        } catch (SecurityException e) {
            log("SEND_REPORT permission : " + e.getMessage());
        }
    }

    private String connectionName(int state) {
        if (state == BluetoothProfile.STATE_CONNECTED) return "CONNECTÉ";
        if (state == BluetoothProfile.STATE_CONNECTING) return "CONNEXION";
        if (state == BluetoothProfile.STATE_DISCONNECTED) return "DÉCONNECTÉ";
        if (state == BluetoothProfile.STATE_DISCONNECTING) return "DÉCONNEXION";
        return "ÉTAT " + state;
    }

    private String hex(byte value) {
        return String.format("%02X", value & 0xFF);
    }

    private String bytesToHex(byte[] data) {
        if (data == null || data.length == 0) return "(vide)";
        StringBuilder out = new StringBuilder();
        for (byte value : data) out.append(hex(value)).append(' ');
        return out.toString().trim();
    }

    @Override
    protected void onDestroy() {
        stopAccelerometer();
        syncModeActive = false;
        syncHandler.removeCallbacks(endSyncWindow);
        if (pairingReceiverRegistered) {
            try { unregisterReceiver(pairingReceiver); } catch (Exception ignored) {}
            pairingReceiverRegistered = false;
        }
        if (hid != null) {
            try {
                if (registered) hid.unregisterApp();
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
            } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
