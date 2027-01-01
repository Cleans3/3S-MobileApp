package dk.bai1;

import javacard.framework.*;

/** Bai 1: nhan chuoi "maNV|hoTen|phongBan|ngayVaoLam" va gui lai dung chuoi do. CLA 80, INS 01. */
public class EchoApplet extends Applet {

    private static final byte CLA_DK = (byte) 0x80;
    private static final byte INS_ECHO = (byte) 0x01;

    // Bo dem tam trong RAM, tao mot lan khi cai dat.
    private final byte[] data = JCSystem.makeTransientByteArray((short) 255, JCSystem.CLEAR_ON_DESELECT);

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new EchoApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        if (buf[ISO7816.OFFSET_CLA] != CLA_DK) {
            ISOException.throwIt(ISO7816.SW_CLA_NOT_SUPPORTED);
        }
        if (buf[ISO7816.OFFSET_INS] != INS_ECHO) {
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        short len = 0;
        short got = apdu.setIncomingAndReceive();
        while (got > 0) {
            Util.arrayCopyNonAtomic(buf, ISO7816.OFFSET_CDATA, data, len, got);
            len += got;
            got = apdu.receiveBytes(ISO7816.OFFSET_CDATA);
        }
        apdu.setOutgoing();
        apdu.setOutgoingLength(len);
        apdu.sendBytesLong(data, (short) 0, len);
    }
}
