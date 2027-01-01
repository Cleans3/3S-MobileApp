package kma.lab2.bai1;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.Util;

/**
 * Bai 1: xac thuc ma PIN.
 * INS 01: xac thuc PIN (du lieu = 4 byte PIN). INS 02: doc wrongTryCounter.
 */
public class PinApplet extends Applet {

    private static final byte INS_VERIFY = (byte) 0x01;
    private static final byte INS_GET_COUNTER = (byte) 0x02;

    private static final byte MAX_TRIES = 3;
    private static final byte PIN_LENGTH = 4;

    private final byte[] pin = { '1', '2', '3', '4' };

    // Doi tuong lien tuc (luu trong EEPROM): khong mat khi reset hoac rut the.
    private byte wrongTryCounter;

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new PinApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_VERIFY:
                verify(apdu, buf);
                break;
            case INS_GET_COUNTER:
                buf[0] = wrongTryCounter;
                apdu.setOutgoingAndSend((short) 0, (short) 1);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private void verify(APDU apdu, byte[] buf) {
        if (wrongTryCounter >= MAX_TRIES) {
            ISOException.throwIt((short) 0x6983); // the da bi khoa
        }
        if (apdu.setIncomingAndReceive() != PIN_LENGTH) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        // Tang TRUOC khi so sanh: rut the dung luc so sanh cung khong duoc them luot thu.
        wrongTryCounter++;
        if (Util.arrayCompare(buf, ISO7816.OFFSET_CDATA, pin, (short) 0, PIN_LENGTH) != 0) {
            // 63 Cx: PIN sai, con x lan thu
            ISOException.throwIt((short) (0x63C0 + MAX_TRIES - wrongTryCounter));
        }
        wrongTryCounter = 0;
    }
}
