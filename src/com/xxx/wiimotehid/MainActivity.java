package com.xxx.wiimotehid;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executor;

public class MainActivity extends Activity {
    private static final int REQUEST_BLUETOOTH_PERMISSIONS = 41;

    private TextView status;
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private boolean profileRequestPending;
    private boolean appRegistered;

    private final Executor mainExecutor = command -> runOnUiThread(command);

    // Minimal generic gamepad descriptor for checking Android HID registration.
    // It is NOT a Wii U Pro Controller descriptor.
    private static final byte[] TEST_REPORT_DESCRIPTOR = new byte[] {
        (byte) 0x05, (byte) 0x01, // Usage Page (Generic Desktop)
        (byte) 0x09, (byte) 0x05, // Usage (Game Pad)
        (byte) 0xA1, (byte) 0x01, // Collection (Application)
        (byte) 0x05, (byte) 0x09, // Usage Page (Button)
        (byte) 0x19, (byte) 0x01, // Usage Minimum (Button 1)
        (byte) 0x29, (byte) 0x08, // Usage Maximum (Button 8)
        (byte) 0x15, (byte) 0x00, // Logical Minimum (0)
        (byte) 0x25, (byte) 0x01, // Logical Maximum (1)
        (byte) 0x75, (byte) 0x01, // Report Size (1)
        (byte) 0x95, (byte) 0x08, // Report Count (8)
        (byte) 0x81, (byte) 0x02, // Input (Data, Variable, Absolute)
        (byte) 0x05, (byte) 0x01, // Usage Page (Generic Desktop)
        (byte) 0x09, (byte) 0x30, // Usage (X)
        (byte) 0x09, (byte) 0x31, // Usage (Y)
        (byte) 0x15, (byte) 0x81, // Logical Minimum (-127)
        (byte) 0x25, (byte) 0x7F, // Logical Maximum (127)
        (byte) 0x75, (byte) 0x08, // Report Size (8)
        (byte) 0x95, (byte) 0x02, // Report Count (2)
        (byte) 0x81, (byte) 0x02, // Input (Data, Variable, Absolute)
        (byte) 0xC0              // End Collection
    };

    private void log(String message) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        status.append("\n[" + time + "] " + message);
    }

    private boolean hasBluetoothPermissions() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED
            && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                    == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);

        TextView heading = new TextView(this);
        heading.setText("WiimoteHID — Diagnostic HID Android\nGalaxy A42 / Android 12");
        heading.setTextSize(20);
        root.addView(heading);

        Button testButton = new Button(this);
        testButton.setText("Tester le profil Bluetooth HID");
        root.addView(testButton);

        Button discoverButton = new Button(this);
        discoverButton.setText("Rendre le téléphone détectable (5 minutes)");
        root.addView(discoverButton);

        Button clearButton = new Button(this);
        clearButton.setText("Effacer les résultats");
        root.addView(clearButton);

        status = new TextView(this);
        status.setTextIsSelectable(true);
        status.setText("Diagnostic prêt. Appuie sur « Tester ».\n");
        ScrollView scroll = new ScrollView(this);
        scroll.addView(status);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        setContentView(root);

        testButton.setOnClickListener(v -> startTest());
        discoverButton.setOnClickListener(v -> requestDiscoverable());
        clearButton.setOnClickListener(v -> status.setText("Résultats effacés.\n"));

        log("Android API " + android.os.Build.VERSION.SDK_INT);
        log("Modèle : " + android.os.Build.MODEL);
    }

    private void requestDiscoverable() {
        if (!hasBluetoothPermissions()) {
            log("Autorisation Bluetooth manquante : appuie d'abord sur Tester.");
            return;
        }
        try {
            Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            intent.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            log("Demande d'activation de la visibilité Bluetooth pendant 300 secondes...");
            startActivity(intent);
        } catch (Exception e) {
            log("Impossible d'ouvrir la demande de visibilité : " + e);
        }
    }

    private String connectionStateName(int state) {
        switch (state) {
            case BluetoothProfile.STATE_DISCONNECTED: return "DÉCONNECTÉ";
            case BluetoothProfile.STATE_CONNECTING: return "CONNEXION EN COURS";
            case BluetoothProfile.STATE_CONNECTED: return "CONNECTÉ";
            case BluetoothProfile.STATE_DISCONNECTING: return "DÉCONNEXION EN COURS";
            default: return "INCONNU (" + state + ")";
        }
    }

    private void startTest() {
        if (!hasBluetoothPermissions()) {
            log("Autorisations Bluetooth nécessaires : demande en cours.");
            requestPermissions(new String[] {
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            }, REQUEST_BLUETOOTH_PERMISSIONS);
            return;
        }

        try {
            adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                log("ÉCHEC : aucun adaptateur Bluetooth détecté.");
                return;
            }
            if (!adapter.isEnabled()) {
                log("Bluetooth désactivé. Active-le dans les paramètres puis recommence.");
                return;
            }
            if (hid != null) {
                log("Le proxy HID est déjà connecté.");
                registerHidApp();
                return;
            }
            if (profileRequestPending) {
                log("Demande de profil HID déjà en cours.");
                return;
            }

            profileRequestPending = true;
            log("Bluetooth actif.");
            log("Demande du profil HID_DEVICE (rôle périphérique)...");

            boolean accepted = adapter.getProfileProxy(
                this,
                new BluetoothProfile.ServiceListener() {
                    @Override
                    public void onServiceConnected(int profile, BluetoothProfile proxy) {
                        profileRequestPending = false;
                        if (profile != BluetoothProfile.HID_DEVICE) {
                            log("Profil inattendu reçu : " + profile);
                            return;
                        }
                        hid = (BluetoothHidDevice) proxy;
                        log("SUCCÈS : proxy BluetoothHidDevice obtenu.");
                        registerHidApp();
                    }

                    @Override
                    public void onServiceDisconnected(int profile) {
                        profileRequestPending = false;
                        hid = null;
                        appRegistered = false;
                        log("Service HID déconnecté (profil " + profile + ").");
                    }
                },
                BluetoothProfile.HID_DEVICE
            );
            log("getProfileProxy() a accepté la demande : " + accepted);
            if (!accepted) {
                profileRequestPending = false;
                log("Le système n'a pas accepté la demande de proxy HID.");
            }
        } catch (SecurityException e) {
            profileRequestPending = false;
            log("AUTORISATION REFUSÉE : " + e.getMessage());
        } catch (Exception e) {
            profileRequestPending = false;
            log("ERREUR : " + e);
        }
    }

    private void registerHidApp() {
        if (hid == null) {
            log("Impossible d'enregistrer : proxy HID indisponible.");
            return;
        }
        if (appRegistered) {
            log("Application de test déjà enregistrée.");
            return;
        }

        try {
            BluetoothHidDeviceAppSdpSettings settings =
                new BluetoothHidDeviceAppSdpSettings(
                    "WiimoteHID Diagnostic",
                    "Generic Bluetooth HID capability test",
                    "FRANKDEV BUILD",
                    (byte) (BluetoothHidDevice.SUBCLASS1_NONE
                        | BluetoothHidDevice.SUBCLASS2_GAMEPAD),
                    TEST_REPORT_DESCRIPTOR
                );

            boolean accepted = hid.registerApp(
                settings,
                null,
                null,
                mainExecutor,
                new BluetoothHidDevice.Callback() {
                    @Override
                    public void onAppStatusChanged(BluetoothDevice pluggedDevice,
                                                   boolean registered) {
                        appRegistered = registered;
                        log(registered
                            ? "SUCCÈS : Android a enregistré l'application HID."
                            : "ÉCHEC : Android signale que l'application HID n'est pas enregistrée.");
                        if (pluggedDevice != null) {
                            log("Périphérique associé : " + pluggedDevice.getName());
                        }
                    }

                    @Override
                    public void onConnectionStateChanged(BluetoothDevice device, int state) {
                        String name = "nom indisponible";
                        String address = "adresse indisponible";
                        try {
                            if (device != null) {
                                if (device.getName() != null) name = device.getName();
                                address = device.getAddress();
                            }
                        } catch (SecurityException e) {
                            log("Permission insuffisante pour lire les détails du périphérique.");
                        }
                        log("CONNEXION HID : " + connectionStateName(state));
                        log("Périphérique : " + name + " / " + address);
                    }

                    @Override
                    public void onGetReport(BluetoothDevice device, byte type,
                                            byte id, int bufferSize) {
                        log("onGetReport : type=" + type + ", id=" + id
                            + ", taille=" + bufferSize);
                    }

                    @Override
                    public void onSetReport(BluetoothDevice device, byte type,
                                            byte id, byte[] data) {
                        log("onSetReport : type=" + type + ", id=" + id
                            + ", octets=" + (data == null ? 0 : data.length));
                    }

                    @Override
                    public void onInterruptData(BluetoothDevice device, byte reportId,
                                                byte[] data) {
                        log("Données HID reçues : reportId=" + reportId
                            + ", octets=" + (data == null ? 0 : data.length));
                    }
                }
            );
            log("registerApp() a accepté la demande : " + accepted);
            log("Attente du résultat asynchrone onAppStatusChanged().");
        } catch (SecurityException e) {
            log("AUTORISATION REFUSÉE pendant registerApp() : " + e.getMessage());
        } catch (Exception e) {
            log("ERREUR registerApp() : " + e);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_BLUETOOTH_PERMISSIONS) {
            if (hasBluetoothPermissions()) {
                log("Autorisations Bluetooth accordées.");
                startTest();
            } else {
                log("AUTORISATIONS INSUFFISANTES : CONNECT et ADVERTISE sont nécessaires.");
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (hid != null && hasBluetoothPermissions()) {
            try {
                if (appRegistered) hid.unregisterApp();
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
            } catch (Exception ignored) {
                // Activity shutdown; nothing else to do.
            }
        }
        super.onDestroy();
    }
}
