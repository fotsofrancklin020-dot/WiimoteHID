# WiimoteHID

Experimental Android Bluetooth HID controller and Wii Remote protocol research.

**Developer:** FRANKDEV BUILD

**Copyright © 2026 FRANKDEV BUILD. All rights reserved.**

Built with Termux, without Gradle.

## Current implementation

- Android Bluetooth HID Device registration for Android 9+.
- Experimental vendor-defined HID report descriptor with Wii Remote report IDs.
- Initial input report payload builders and report length tables.
- HID callbacks for GET_REPORT, SET_REPORT, interrupt data, protocol changes and virtual cable unplug.
- Initial parsing and diagnostics for console output reports.

## Important compatibility status

This is an experimental protocol implementation, not a confirmed Wii Remote replacement.
Successful Android HID registration does not prove that a Wii U/vWii console will recognize or pair with this device. The public Android HID API may also limit control over Bluetooth identity fields required by Nintendo hardware.

Status responses, button transmission, motion/IR data, complete memory/register emulation and console pairing tests remain incomplete.
