package bai3_Transaction;

import javacard.framework.*;

/** Bien cuc bo va doi tuong tam thoi trong giao dich. INS 00. */
public class Applet2 extends Applet {

    private byte[] buffer1; // lien tuc (EEPROM)
    private byte[] buffer2; // tam thoi (RAM)

    private Applet2() {
        // Tao mang mot lan trong ham tao de khong ton bo nho sau moi lenh.
        buffer1 = new byte[3];
        buffer2 = JCSystem.makeTransientByteArray((short) 3, JCSystem.CLEAR_ON_RESET);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new Applet2().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        if (buf[ISO7816.OFFSET_INS] != (byte) 0x00) {
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        JCSystem.beginTransaction();
        for (byte i = 0; i < 3; i++) {
            buffer1[i] = (byte) (i + 1);
            buffer2[i] = (byte) (2 * (byte) (i + 1));
        }
        byte a_local = 1;
        JCSystem.abortTransaction();

        apdu.setOutgoing();
        apdu.setOutgoingLength((short) 7);
        apdu.sendBytesLong(buffer1, (short) 0, (short) 3);
        apdu.sendBytesLong(buffer2, (short) 0, (short) 3);
        buf[0] = a_local;
        apdu.sendBytes((short) 0, (short) 1);
    }
}
