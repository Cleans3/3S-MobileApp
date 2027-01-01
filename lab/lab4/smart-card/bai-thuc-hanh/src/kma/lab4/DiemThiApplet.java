package kma.lab4;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;

/**
 * Luu diem thi sinh vien.
 * diemThi = [ID mon 1, diem 1, ID mon 2, diem 2, ...]
 * INS 00: in ID sinh vien va so mon thi.  INS 01: nhap diem (cac cap ID, diem).
 * INS 02: in diem.  INS 03: sua diem (ID, diem moi).  INS 04: xoa diem (ID).
 */
public class DiemThiApplet extends Applet {

    private static final byte INS_INFO = (byte) 0x00;
    private static final byte INS_NHAP = (byte) 0x01;
    private static final byte INS_IN = (byte) 0x02;
    private static final byte INS_SUA = (byte) 0x03;
    private static final byte INS_XOA = (byte) 0x04;

    private static final byte SV_ID_LENGTH = 4;
    private static final byte DEFAULT_SO_MON = 9;
    private static final byte MAX_DIEM = 10;

    private final byte[] sinhVien = { 'S', 'V', '0', '1' };
    private byte soMonThi = DEFAULT_SO_MON;
    private final byte[] diemThi;
    private short length; // so byte da dung trong diemThi (= 2 x so mon da nhap)

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new DiemThiApplet(bArray, bOffset);
    }

    // Tham so cai dat: [Li][AID][Lc][thong tin dieu khien][La][ID sinh vien (4), so mon (1)]
    private DiemThiApplet(byte[] bArray, short bOffset) {
        byte aidLength = bArray[bOffset];
        short aidOffset = (short) (bOffset + 1);
        short offset = (short) (aidOffset + aidLength);
        offset += (short) (bArray[offset] + 1); // bo qua thong tin dieu khien
        byte dataLength = bArray[offset];
        offset++;

        // La = 0: giu gia tri mac dinh SV01, 9 mon.
        if (dataLength != 0) {
            if (dataLength != (byte) (SV_ID_LENGTH + 1) || bArray[(short) (offset + SV_ID_LENGTH)] <= 0) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
            Util.arrayCopy(bArray, offset, sinhVien, (short) 0, SV_ID_LENGTH);
            soMonThi = bArray[(short) (offset + SV_ID_LENGTH)];
        }
        diemThi = new byte[(short) (soMonThi * 2)];

        if (aidLength == 0) {
            register();
        } else {
            register(bArray, aidOffset, aidLength);
        }
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_INFO:
                Util.arrayCopyNonAtomic(sinhVien, (short) 0, buf, (short) 0, SV_ID_LENGTH);
                buf[SV_ID_LENGTH] = soMonThi;
                apdu.setOutgoingAndSend((short) 0, (short) (SV_ID_LENGTH + 1));
                return;
            case INS_NHAP:
                nhapDiem(apdu, buf);
                break;
            case INS_IN:
                break;
            case INS_SUA:
                suaDiem(apdu, buf);
                break;
            case INS_XOA:
                xoaDiem(apdu, buf);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        inDiem(apdu); // in diem, va in lai sau moi lan nhap, sua, xoa
    }

    private void nhapDiem(APDU apdu, byte[] buf) {
        short n = receive(apdu);
        if (n == 0 || (short) (n % 2) != 0) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        if ((short) (length + n) > (short) diemThi.length) {
            ISOException.throwIt(ISO7816.SW_FILE_FULL); // 6A 84: vuot qua so mon thi
        }
        // Kiem tra het roi moi ghi: mot cap sai thi khong cap nao duoc luu.
        short end = (short) (ISO7816.OFFSET_CDATA + n);
        for (short i = ISO7816.OFFSET_CDATA; i < end; i += 2) {
            kiemTraDiem(buf[(short) (i + 1)]);
            if (timMon(buf[i]) >= 0) {
                ISOException.throwIt((short) 0x6A89); // ID mon da co
            }
            for (short j = ISO7816.OFFSET_CDATA; j < i; j += 2) {
                if (buf[j] == buf[i]) {
                    ISOException.throwIt((short) 0x6A89); // trung ID trong cung lenh
                }
            }
        }
        JCSystem.beginTransaction();
        Util.arrayCopy(buf, ISO7816.OFFSET_CDATA, diemThi, length, n);
        length += n;
        JCSystem.commitTransaction();
    }

    private void suaDiem(APDU apdu, byte[] buf) {
        if (receive(apdu) != 2) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        byte diem = buf[(short) (ISO7816.OFFSET_CDATA + 1)];
        kiemTraDiem(diem);
        short viTri = timMonBatBuoc(buf[ISO7816.OFFSET_CDATA]);
        diemThi[(short) (viTri + 1)] = diem;
    }

    private void xoaDiem(APDU apdu, byte[] buf) {
        if (receive(apdu) != 1) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        short viTri = timMonBatBuoc(buf[ISO7816.OFFSET_CDATA]);
        // Don cac mon phia sau len; mang va do dai doi cung mot giao dich.
        JCSystem.beginTransaction();
        Util.arrayCopy(diemThi, (short) (viTri + 2), diemThi, viTri, (short) (length - viTri - 2));
        length -= 2;
        JCSystem.commitTransaction();
    }

    private void inDiem(APDU apdu) {
        apdu.setOutgoing();
        apdu.setOutgoingLength(length);
        apdu.sendBytesLong(diemThi, (short) 0, length);
    }

    private short receive(APDU apdu) {
        short lc = (short) (apdu.getBuffer()[ISO7816.OFFSET_LC] & 0xFF);
        if (apdu.setIncomingAndReceive() != lc) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        return lc;
    }

    private void kiemTraDiem(byte diem) {
        if (diem < 0 || diem > MAX_DIEM) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA); // diem phai tu 0 den 10
        }
    }

    /** Vi tri cua ID mon trong diemThi, hoac -1. */
    private short timMon(byte id) {
        for (short i = 0; i < length; i += 2) {
            if (diemThi[i] == id) {
                return i;
            }
        }
        return -1;
    }

    private short timMonBatBuoc(byte id) {
        short viTri = timMon(id);
        if (viTri < 0) {
            ISOException.throwIt((short) 0x6A88); // khong tim thay mon
        }
        return viTri;
    }
}
