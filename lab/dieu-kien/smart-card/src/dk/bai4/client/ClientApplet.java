package dk.bai4.client;

import dk.bai4.server.LuongInterface;
import javacard.framework.*;

/** Applet khach. CLA 80, INS 10, P1 = ma nhan vien, P2 = 00: in muc luong. */
public class ClientApplet extends Applet {

    private static final byte CLA_DK = (byte) 0x80;
    private static final byte INS_XEM_LUONG = (byte) 0x10;

    // AID cua applet may chu: 11 22 33 44 77 01 01
    private static final byte[] SERVER_AID = { 0x11, 0x22, 0x33, 0x44, 0x77, 0x01, 0x01 };

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new ClientApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        if (buf[ISO7816.OFFSET_CLA] != CLA_DK) {
            ISOException.throwIt(ISO7816.SW_CLA_NOT_SUPPORTED);
        }
        if (buf[ISO7816.OFFSET_INS] != INS_XEM_LUONG) {
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        if (buf[ISO7816.OFFSET_P2] != 0) {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
        AID server = JCSystem.lookupAID(SERVER_AID, (short) 0, (byte) SERVER_AID.length);
        if (server == null) {
            ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND); // chua cai applet may chu
        }
        LuongInterface sio = (LuongInterface) JCSystem.getAppletShareableInterfaceObject(server, (byte) 0);
        if (sio == null) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        byte luong = sio.xemLuong(buf[ISO7816.OFFSET_P1]);
        if (luong < 0) {
            ISOException.throwIt((short) 0x6A88); // ma nhan vien khong ton tai
        }
        buf[0] = luong;
        apdu.setOutgoingAndSend((short) 0, (short) 1);
    }
}
