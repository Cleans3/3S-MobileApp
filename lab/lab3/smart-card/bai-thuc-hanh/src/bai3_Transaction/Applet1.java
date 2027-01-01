package bai3_Transaction;

import javacard.framework.*;

/** Huy giao dich giua chung. INS 00: thuc hien giao dich. INS 01: gui buffer2. */
public class Applet1 extends Applet {

    final static byte INS_TRANSACTION = (byte) 0x00;
    final static byte INS_SEND = (byte) 0x01;

    private byte[] buffer1, buffer2; // doi tuong lien tuc (EEPROM)

    private Applet1() {
        buffer1 = new byte[10];
        buffer2 = new byte[10];
        for (short i = 0; i < 10; i++) {
            buffer1[i] = (byte) i;
        }
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new Applet1().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_TRANSACTION:
                JCSystem.beginTransaction();
                for (short i = 0; i < 10; i++) {
                    buffer2[i] = buffer1[i];
                    if (i == (short) 5) {
                        JCSystem.abortTransaction(); // phan tu 0..5 tro ve gia tri cu
                        JCSystem.beginTransaction(); // giao dich moi cho i > 5
                    }
                }
                JCSystem.commitTransaction();
                break;
            case INS_SEND:
                apdu.setOutgoing();
                apdu.setOutgoingLength((short) 10);
                apdu.sendBytesLong(buffer2, (short) 0, (short) 10);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }
}
