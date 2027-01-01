package dk.bai4.server;

import javacard.framework.*;

/**
 * Applet may chu: giu danh sach diem danh va muc luong cua nhan vien.
 * CLA 80. INS 01, P1 = ma NV: diem danh. INS 02: in danh sach [ma NV, da diem danh].
 */
public class HostApplet extends Applet implements LuongInterface {

    private static final byte INS_DIEM_DANH = (byte) 0x01;
    private static final byte INS_DANH_SACH = (byte) 0x02;

    // AID cua applet khach duoc phep xem luong: 11 22 33 44 77 02 01
    private static final byte[] CLIENT_AID = { 0x11, 0x22, 0x33, 0x44, 0x77, 0x02, 0x01 };

    private final byte[] maNV = { 0x20, 0x01, 0x02 }; // 0x20 = 32 (CT070132)
    private final byte[] luong = { 15, 10, 12 };      // trieu dong
    private final byte[] diemDanh = new byte[3];      // 0 = vang, 1 = co mat

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new HostApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_DIEM_DANH:
                short i = timNV(buf[ISO7816.OFFSET_P1]);
                if (i < 0) {
                    ISOException.throwIt((short) 0x6A88);
                }
                diemDanh[i] = 1;
                break;
            case INS_DANH_SACH:
                short n = 0;
                for (short k = 0; k < (short) maNV.length; k++) {
                    buf[n++] = maNV[k];
                    buf[n++] = diemDanh[k];
                }
                apdu.setOutgoingAndSend((short) 0, n);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    public Shareable getShareableInterfaceObject(AID clientAID, byte parameter) {
        // Chi chia se cho dung applet khach.
        if (clientAID == null || !clientAID.equals(CLIENT_AID, (short) 0, (byte) CLIENT_AID.length)) {
            return null;
        }
        return this;
    }

    public byte xemLuong(byte ma) {
        short i = timNV(ma);
        return (i < 0) ? (byte) -1 : luong[i];
    }

    private short timNV(byte ma) {
        for (short i = 0; i < (short) maNV.length; i++) {
            if (maNV[i] == ma) {
                return i;
            }
        }
        return -1;
    }
}
