package kma.lab2.bai2;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;

/**
 * Bai 2: nhap "maSV|hotenSV|ngaysinh|quequan" vao bo dem tam, in ra roi giai phong bo dem.
 * INS 01: nhap du lieu. INS 02: in ra va xoa bo dem.
 */
public class TempBufferApplet extends Applet {

    private static final byte INS_INPUT = (byte) 0x01;
    private static final byte INS_PRINT = (byte) 0x02;

    private static final short BUFFER_SIZE = 128;

    // Doi tuong tam thoi trong RAM, tu bi xoa khi bo chon applet hoac reset the.
    private final byte[] tempBuffer;
    private final short[] tempLength; // so byte dang co trong bo dem

    private TempBufferApplet() {
        tempBuffer = JCSystem.makeTransientByteArray(BUFFER_SIZE, JCSystem.CLEAR_ON_DESELECT);
        tempLength = JCSystem.makeTransientShortArray((short) 1, JCSystem.CLEAR_ON_DESELECT);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new TempBufferApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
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
            case INS_PRINT:
                print(apdu);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private void input(APDU apdu, byte[] buf) {
        short total = (short) (buf[ISO7816.OFFSET_LC] & 0xFF);
        if (total > BUFFER_SIZE) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        short pos = 0;
        short got = apdu.setIncomingAndReceive();
        while (got > 0) {
            Util.arrayCopyNonAtomic(buf, ISO7816.OFFSET_CDATA, tempBuffer, pos, got);
            pos += got;
            got = apdu.receiveBytes(ISO7816.OFFSET_CDATA);
        }
        tempLength[0] = pos;
    }

    private void print(APDU apdu) {
        short len = tempLength[0];
        if (len == 0) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED); // bo dem rong
        }
        apdu.setOutgoing();
        apdu.setOutgoingLength(len);
        apdu.sendBytesLong(tempBuffer, (short) 0, len);

        // Giai phong bo dem: Java Card khong co free(), nen xoa sach noi dung de dung lai.
        Util.arrayFillNonAtomic(tempBuffer, (short) 0, BUFFER_SIZE, (byte) 0);
        tempLength[0] = 0;
    }
}
