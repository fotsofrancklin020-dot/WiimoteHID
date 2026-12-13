package com.xxx.wiimotehid;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * Experimental Wii Remote HID report definitions.
 *
 * The Wii Remote uses vendor-defined report payloads. This class describes
 * known report IDs and payload lengths; it does not claim Wii U compatibility.
 * Input reports travel from this Android HID device to the console.
 * Output reports travel from the console to this Android HID device.
 */
public final class WiiRemoteProtocol {
    public static final int REPORT_OUTPUT_RUMBLE = 0x10;
    public static final int REPORT_OUTPUT_LEDS = 0x11;
    public static final int REPORT_OUTPUT_MODE = 0x12;
    public static final int REPORT_OUTPUT_IR_ENABLE = 0x13;
    public static final int REPORT_OUTPUT_SPEAKER_ENABLE = 0x14;
    public static final int REPORT_OUTPUT_STATUS_REQUEST = 0x15;
    public static final int REPORT_OUTPUT_MEMORY_WRITE = 0x16;
    public static final int REPORT_OUTPUT_MEMORY_READ = 0x17;
    public static final int REPORT_OUTPUT_SPEAKER_DATA = 0x18;
    public static final int REPORT_OUTPUT_SPEAKER_MUTE = 0x19;
    public static final int REPORT_OUTPUT_IR_ENABLE_2 = 0x1A;

    public static final int REPORT_INPUT_STATUS = 0x20;
    public static final int REPORT_INPUT_MEMORY_DATA = 0x21;
    public static final int REPORT_INPUT_ACK = 0x22;
    public static final int REPORT_INPUT_BUTTONS = 0x30;
    public static final int REPORT_INPUT_BUTTONS_ACCEL = 0x31;

    public static final int MODE_BUTTONS = 0x30;
    public static final int MODE_BUTTONS_ACCEL = 0x31;

    private static final int[] INPUT_IDS = {
        0x20, 0x21, 0x22, 0x30, 0x31, 0x32, 0x33,
        0x34, 0x35, 0x36, 0x37, 0x3D
    };
    private static final int[] INPUT_LENGTHS = {
        6, 21, 4, 2, 5, 10, 17, 21, 21, 21, 21, 21
    };
    private static final int[] OUTPUT_IDS = {
        0x10, 0x11, 0x12, 0x13, 0x14, 0x15,
        0x16, 0x17, 0x18, 0x19, 0x1A
    };
    private static final int[] OUTPUT_LENGTHS = {
        1, 1, 2, 1, 1, 1, 21, 6, 21, 1, 1
    };

    private WiiRemoteProtocol() {}

    /**
     * HID report map: opaque vendor-defined byte payloads with Wii Remote
     * report IDs and documented lengths. Report IDs are supplied separately
     * by Android's BluetoothHidDevice API.
     */
    public static byte[] createReportDescriptor() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, 0x06, 0x00, 0xFF); // Usage Page: Vendor Defined 0xFF00
        write(out, 0x09, 0x01);       // Usage
        write(out, 0xA1, 0x01);       // Application Collection
        write(out, 0x15, 0x00);       // Logical Minimum 0
        write(out, 0x26, 0xFF, 0x00);// Logical Maximum 255
        write(out, 0x75, 0x08);       // Report Size 8 bits

        for (int i = 0; i < INPUT_IDS.length; i++) {
            addReport(out, INPUT_IDS[i], INPUT_LENGTHS[i], 0x81);
        }
        for (int i = 0; i < OUTPUT_IDS.length; i++) {
            addReport(out, OUTPUT_IDS[i], OUTPUT_LENGTHS[i], 0x91);
        }

        write(out, 0xC0);             // End Collection
        return out.toByteArray();
    }

    private static void addReport(ByteArrayOutputStream out,
            int reportId, int payloadLength, int directionTag) {
        write(out, 0x85, reportId);   // Report ID
        write(out, 0x95, payloadLength); // Report Count
        write(out, directionTag, 0x02);  // Input or Output, Data/Variable/Absolute
    }

    private static void write(ByteArrayOutputStream out, int... values) {
        for (int value : values) out.write(value & 0xFF);
    }

    public static int inputPayloadLength(int reportId) {
        for (int i = 0; i < INPUT_IDS.length; i++) {
            if (INPUT_IDS[i] == reportId) return INPUT_LENGTHS[i];
        }
        return -1;
    }

    public static int outputPayloadLength(int reportId) {
        for (int i = 0; i < OUTPUT_IDS.length; i++) {
            if (OUTPUT_IDS[i] == reportId) return OUTPUT_LENGTHS[i];
        }
        return -1;
    }

    public static byte[] buttonsReport(byte[] buttons) {
        byte[] report = new byte[2];
        if (buttons != null) {
            System.arraycopy(buttons, 0, report, 0, Math.min(2, buttons.length));
        }
        return report;
    }

    /**
     * 0x31 payload: core buttons plus 8-bit accelerometer MSBs.
     * X low two bits occupy button byte 0 bits 5-6; Y/Z low bits
     * occupy button byte 1 bits 4-5, as in the Wii Remote report format.
     * Inputs are 10-bit values in the range 0..1023.
     */
    public static byte[] buttonsAccelerometerReport(
            byte[] buttons, int accelX, int accelY, int accelZ) {
        byte[] report = new byte[5];
        int b0 = buttons != null && buttons.length > 0 ? buttons[0] & 0xFF : 0;
        int b1 = buttons != null && buttons.length > 1 ? buttons[1] & 0xFF : 0;
        int x = clamp10(accelX);
        int y = clamp10(accelY);
        int z = clamp10(accelZ);

        b0 = (b0 & 0x9F) | ((x & 0x03) << 5);
        b1 = (b1 & 0xCF) | ((z & 0x01) << 5) | ((y & 0x01) << 4);
        report[0] = (byte) b0;
        report[1] = (byte) b1;
        report[2] = (byte) (x >> 2);
        report[3] = (byte) (y >> 2);
        report[4] = (byte) (z >> 2);
        return report;
    }

    private static int clamp10(int value) {
        return Math.max(0, Math.min(1023, value));
    }

    /** 0x20 status payload: buttons(2), flags, reserved(2), battery level. */
    public static byte[] statusReport(byte[] buttons, int flags,
            int reserved1, int reserved2, int batteryLevel) {
        byte[] report = new byte[6];
        if (buttons != null) {
            System.arraycopy(buttons, 0, report, 0, Math.min(2, buttons.length));
        }
        report[2] = (byte) clampByte(flags);
        report[3] = (byte) clampByte(reserved1);
        report[4] = (byte) clampByte(reserved2);
        report[5] = (byte) clampByte(batteryLevel);
        return report;
    }

    /** 0x22 acknowledgement payload: buttons(2), acknowledged output ID, result. */
    public static byte[] acknowledgement(byte[] buttons,
            int outputReportId, int result) {
        byte[] report = new byte[4];
        if (buttons != null) {
            System.arraycopy(buttons, 0, report, 0, Math.min(2, buttons.length));
        }
        report[2] = (byte) clampByte(outputReportId);
        report[3] = (byte) clampByte(result);
        return report;
    }

    public static byte[] emptyInputReport(int reportId) {
        int length = inputPayloadLength(reportId);
        return length < 0 ? null : new byte[length];
    }

    public static boolean isKnownOutputReport(int reportId) {
        return outputPayloadLength(reportId) >= 0;
    }

    public static boolean outputRequestsAcknowledgement(byte[] payload) {
        return payload != null && payload.length > 0 && (payload[0] & 0x02) != 0;
    }

    private static int clampByte(int value) {
        return Math.max(0, Math.min(255, value));
    }
}
