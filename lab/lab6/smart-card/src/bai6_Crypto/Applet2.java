package bai6_Crypto;

import javacard.framework.*;
import javacard.security.*;

/** Nhu Applet1 nhung dung InitializedMessageDigest (Java Card 2.2.2). INS 00. */
public class Applet2 extends Applet {

    private InitializedMessageDigest sha;
    private byte[] m1, m2, m3;

    private Applet2() {
        sha = MessageDigest.getInitializedMessageDigestInstance(MessageDigest.ALG_SHA, false);
        m1 = new byte[] { 0x01, 0x02 };
        m2 = new byte[] { 0x03, 0x04, 0x05 };
        m3 = new byte[] { 0x06, 0x07 };
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new Applet2().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        if (buf[ISO7816.OFFSET_INS] != (byte) 0x00) {
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        sha.update(m1, (short) 0, (short) m1.length);
        sha.update(m2, (short) 0, (short) m2.length);
        short ret = sha.doFinal(m3, (short) 0, (short) m3.length, buf, (short) 0);
        apdu.setOutgoingAndSend((short) 0, ret);
    }
}
