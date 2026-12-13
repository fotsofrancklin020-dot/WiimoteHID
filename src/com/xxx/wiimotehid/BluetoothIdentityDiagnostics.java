package com.xxx.wiimotehid;

/**
 * Honest diagnostics for the Bluetooth identity requested through Android's
 * public BluetoothHidDevice API. This class does not inspect the live SDP
 * database or claim that Android published Nintendo's hardware identity.
 */
public final class BluetoothIdentityDiagnostics {
    private BluetoothIdentityDiagnostics() {}

    public static String[] inspect(String name, String description,
            String provider, byte subclass, byte[] descriptor, int sdkInt) {
        int length = descriptor == null ? 0 : descriptor.length;
        String prefix = hexPrefix(descriptor, 12);
        boolean vendorPage = descriptor != null && descriptor.length >= 3
                && (descriptor[0] & 0xFF) == 0x06
                && (descriptor[1] & 0xFF) == 0x00
                && (descriptor[2] & 0xFF) == 0xFF;

        return new String[] {
            "===== AUDIT IDENTITÉ HID / SDP =====",
            "API Android : " + sdkInt,
            "Nom SDP HID demandé : " + safe(name),
            "Description demandée : " + safe(description),
            "Fournisseur déclaré : " + safe(provider),
            "Sous-classe HID demandée : 0x" + hex(subclass),
            "Descripteur HID : " + length + " octets ; préfixe=" + prefix,
            vendorPage
                ? "Usage Page détectée : Vendor Defined 0xFF00 (pas une preuve d'identité Nintendo)"
                : "Usage Page : non reconnue par ce diagnostic",
            "VID/PID Nintendo 0x057E:0x0306 : non configurables via BluetoothHidDeviceAppSdpSettings public",
            "Device ID SDP 0x1200 : aucun réglage public exposé par cette API",
            "Class of Device local : aucun réglage public exposé par cette API",
            "PSM HID 0x0011/0x0013 : transport géré par la pile Android ; sockets/CID non inspectables ici",
            "IMPORTANT : ces lignes décrivent les paramètres demandés à Android, pas une capture SDP réelle.",
            "===================================="
        };
    }

    private static String safe(String value) {
        return value == null ? "(null)" : value;
    }

    private static String hex(byte value) {
        return String.format("%02X", value & 0xFF);
    }

    private static String hexPrefix(byte[] data, int maxBytes) {
        if (data == null || data.length == 0) return "(vide)";
        StringBuilder out = new StringBuilder();
        int count = Math.min(data.length, maxBytes);
        for (int i = 0; i < count; i++) {
            if (i > 0) out.append(' ');
            out.append(hex(data[i]));
        }
        if (data.length > count) out.append(" …");
        return out.toString();
    }
}
