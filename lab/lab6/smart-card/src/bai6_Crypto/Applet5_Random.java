package bai6_Crypto;

import javacard.framework.*;
import javacard.security.*;

/** Sinh 10 byte gia ngau nhien. INS 00. */
public class Applet5_Random extends Applet {

    private byte[] seed;
    private RandomData ranData;

    private Applet5_Random() {
        seed = new byte[] { 0x01, 0x02, 0x03 }; // mam ngau nhien
        ranData = RandomData.getInstance(RandomData.ALG_PSEUDO_RANDOM);
        ranData.setSeed(seed, (short) 0, (short) seed.length);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new Applet5_Random().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        if (buf[ISO7816.OFFSET_INS] != (byte) 0x00) {
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
        short ranLen = (short) 10;
        ranData.generateData(buf, (short) 0, ranLen);
        apdu.setOutgoingAndSend((short) 0, ranLen);
    }
}
