package slavePack;

import javacard.framework.*;
import masterPack.masterInterface;

/**
 * INS 00: lay mang cua masterApp.      INS 01: tinhDiem voi kieu co ban.
 * INS 02: dung truong static.          INS 03: dung truong khong static (doi tuong chua tao).
 * INS 04: truyen mang rieng cua slaveApp sang masterApp (tuong lua chan).
 */
public class slaveApp extends Applet {

    final static byte[] serverAID = { 0x11, 0x22, 0x33, 0x44, 0x55, 0x05, 0x00, 0x00 };

    private sinhVienThuong sv1; // co y KHONG tao bang new
    private byte[] array = new byte[5];

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new slaveApp().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        AID masterAID = JCSystem.lookupAID(serverAID, (short) 0, (byte) serverAID.length);
        if (masterAID == null) {
            ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND); // chua cai masterApp
        }
        masterInterface sio =
                (masterInterface) JCSystem.getAppletShareableInterfaceObject(masterAID, (byte) 0x00);
        if (sio == null) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }

        short len = 1;
        switch (buf[ISO7816.OFFSET_INS]) {
            case (byte) 0x00:
                len = sio.getArray(buf); // bo dem APDU la mang toan cuc
                break;
            case (byte) 0x01:
                byte diemToan = (byte) 0x08;
                byte diemVan = (byte) 0x09;
                buf[0] = sio.tinhDiem(diemToan, diemVan);
                break;
            case (byte) 0x02:
                sinhVien.diemToan = (byte) 0x08;
                sinhVien.diemVan = (byte) 0x09;
                sinhVien.diemTB = sio.tinhDiem(sinhVien.diemToan, sinhVien.diemVan);
                buf[0] = sinhVien.diemTB;
                break;
            case (byte) 0x03:
                sv1.diemToan = (byte) 0x08; // sv1 = null -> loi 6F 00
                sv1.diemVan = (byte) 0x09;
                sv1.diemTB = sio.tinhDiem(sv1.diemToan, sv1.diemVan);
                buf[0] = sv1.diemTB;
                break;
            case (byte) 0x04:
                len = sio.getArray(array); // masterApp khong duoc ghi vao mang nay
                Util.arrayCopy(array, (short) 0, buf, (short) 0, len);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        apdu.setOutgoingAndSend((short) 0, len);
    }
}
