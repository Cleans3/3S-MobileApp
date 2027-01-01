package dk.bai2;

import javacard.framework.*;

/** Bai 2: luu du lieu vao tempBuffer. INS 01: nhap. INS 02: doc lai. INS 03: xoa bo dem. */
public class BufferApplet extends Applet {

    private static final byte INS_INPUT = (byte) 0x01;
    private static final byte INS_READ = (byte) 0x02;
    private static final byte INS_CLEAR = (byte) 0x03;

    private static final short BUFFER_SIZE = 128;

    private final byte[] tempBuffer; // RAM
    private final short[] tempLength; // RAM: so byte dang co

    private BufferApplet() {
        tempBuffer = JCSystem.makeTransientByteArray(BUFFER_SIZE, JCSystem.CLEAR_ON_DESELECT);
        tempLength = JCSystem.makeTransientShortArray((short) 1, JCSystem.CLEAR_ON_DESELECT);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new BufferApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_INPUT:
                input(apdu, buf);
                break;
            case INS_READ:
                short len = tempLength[0];
                if (len == 0) {
                    ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
                }
                apdu.setOutgoing();
                apdu.setOutgoingLength(len);
                apdu.sendBytesLong(tempBuffer, (short) 0, len);
                break;
            case INS_CLEAR:
                clear();
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private void input(APDU apdu, byte[] buf) {
        if ((short) (buf[ISO7816.OFFSET_LC] & 0xFF) > BUFFER_SIZE) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        clear(); // khong de sot du lieu cu
        short pos = 0;
        short got = apdu.setIncomingAndReceive();
        while (got > 0) {
            Util.arrayCopyNonAtomic(buf, ISO7816.OFFSET_CDATA, tempBuffer, pos, got);
            pos += got;
            got = apdu.receiveBytes(ISO7816.OFFSET_CDATA);
        }
        tempLength[0] = pos;
    }

    /** Lenh xoa du lieu trong bo dem: ghi 00 len toan bo mang. */
    private void clear() {
        Util.arrayFillNonAtomic(tempBuffer, (short) 0, BUFFER_SIZE, (byte) 0);
        tempLength[0] = 0;
    }
}
