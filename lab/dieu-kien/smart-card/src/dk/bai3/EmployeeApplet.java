package dk.bai3;

import javacard.framework.*;

/**
 * Bai 3: luu thong tin nhan vien.
 * INS 01: nhap "maNV|hoTen|phongBan|ngayVaoLam".
 * INS 02, P1 = case: 1 ma NV, 2 ho ten, 3 phong ban, 4 toan bo.
 */
public class EmployeeApplet extends Applet {

    private static final byte INS_INPUT = (byte) 0x01;
    private static final byte INS_PRINT = (byte) 0x02;

    private static final byte SEP = (byte) '|';
    private static final short MAX_LEN = 200;
    private static final short MAX_ID = 16;

    private final byte[] data = new byte[MAX_LEN]; // thong tin day du
    private short dataLen;
    private final byte[] defaultId = new byte[MAX_ID]; // ma NV tu tham so cai dat
    private short defaultIdLen;
    private final byte[] temp = JCSystem.makeTransientByteArray(MAX_LEN, JCSystem.CLEAR_ON_DESELECT);

    // Tham so cai dat: [Li][AID][Lc][thong tin dieu khien][La][ma NV]
    private EmployeeApplet(byte[] bArray, short bOffset) {
        byte aidLen = bArray[bOffset];
        short aidOff = (short) (bOffset + 1);
        short off = (short) (aidOff + aidLen);
        off += (short) (bArray[off] + 1);
        short idLen = (short) (bArray[off] & 0xFF);
        off++;
        if (idLen == 0) { // ma NV mac dinh
            byte[] id = { 'C', 'T', '0', '7', '0', '1', '3', '2' };
            defaultIdLen = (short) id.length;
            Util.arrayCopy(id, (short) 0, defaultId, (short) 0, defaultIdLen);
        } else {
            if (idLen > MAX_ID) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
            defaultIdLen = idLen;
            Util.arrayCopy(bArray, off, defaultId, (short) 0, idLen);
        }
        if (aidLen == 0) {
            register();
        } else {
            register(bArray, aidOff, aidLen);
        }
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new EmployeeApplet(bArray, bOffset);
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
                print(apdu, buf[ISO7816.OFFSET_P1]);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private void input(APDU apdu, byte[] buf) {
        if ((short) (buf[ISO7816.OFFSET_LC] & 0xFF) > MAX_LEN) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        short len = 0;
        short got = apdu.setIncomingAndReceive();
        while (got > 0) {
            Util.arrayCopyNonAtomic(buf, ISO7816.OFFSET_CDATA, temp, len, got);
            len += got;
            got = apdu.receiveBytes(ISO7816.OFFSET_CDATA);
        }
        short seps = 0;
        for (short i = 0; i < len; i++) {
            if (temp[i] == SEP) {
                seps++;
            }
        }
        if (seps != 3) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        JCSystem.beginTransaction();
        Util.arrayCopy(temp, (short) 0, data, (short) 0, len);
        dataLen = len;
        JCSystem.commitTransaction();
    }

    private void print(APDU apdu, byte menu) {
        switch (menu) {
            case 1: // ma nhan vien: chua nhap thi tra ma mac dinh
                if (dataLen == 0) {
                    send(apdu, defaultId, (short) 0, defaultIdLen);
                } else {
                    sendField(apdu, (short) 1);
                }
                break;
            case 2: // ho ten
                sendField(apdu, (short) 2);
                break;
            case 3: // phong ban
                sendField(apdu, (short) 3);
                break;
            case 4: // toan bo thong tin
                requireData();
                send(apdu, data, (short) 0, dataLen);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
    }

    private void sendField(APDU apdu, short field) {
        requireData();
        short start = 0;
        short n = 1;
        short i = 0;
        for (; i < dataLen; i++) {
            if (data[i] == SEP) {
                if (n == field) {
                    break;
                }
                n++;
                start = (short) (i + 1);
            }
        }
        send(apdu, data, start, (short) (i - start));
    }

    private void requireData() {
        if (dataLen == 0) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
    }

    private void send(APDU apdu, byte[] src, short off, short len) {
        apdu.setOutgoing();
        apdu.setOutgoingLength(len);
        apdu.sendBytesLong(src, off, len);
    }
}
