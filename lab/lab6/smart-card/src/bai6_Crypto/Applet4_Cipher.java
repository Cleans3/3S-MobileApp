package bai6_Crypto;

import javacard.framework.*;
import javacard.security.*;
import javacardx.crypto.Cipher;

/** Ma hoa va giai ma AES-128 ECB khong dem. INS 00: ma hoa. INS 01: giai ma. */
public class Applet4_Cipher extends Applet {

    private static final byte INS_ENCRYPT = (byte) 0x00;
    private static final byte INS_DECRYPT = (byte) 0x01;

    private byte[] in, enc_buffer, dec_buffer, keyData;
    private AESKey aesKey;
    private Cipher cipher;
    private short keyLen;

    private Applet4_Cipher() {
        keyLen = (short) (KeyBuilder.LENGTH_AES_128 / 8);
        in = new byte[keyLen];
        enc_buffer = new byte[keyLen];
        dec_buffer = new byte[keyLen];
        keyData = new byte[keyLen];
        for (byte i = 0; i < (byte) keyLen; i++) {
            keyData[i] = i;              // khoa 00 01 ... 0F
            in[i] = (byte) (i + 1);      // ban ro 01 02 ... 10
        }
        cipher = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_ECB_NOPAD, false);
        aesKey = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES, KeyBuilder.LENGTH_AES_128, false);
        aesKey.setKey(keyData, (short) 0);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new Applet4_Cipher().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        switch (apdu.getBuffer()[ISO7816.OFFSET_INS]) {
            case INS_ENCRYPT:
                crypt(apdu, Cipher.MODE_ENCRYPT, in, enc_buffer);
                break;
            case INS_DECRYPT:
                crypt(apdu, Cipher.MODE_DECRYPT, enc_buffer, dec_buffer);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private void crypt(APDU apdu, byte mode, byte[] src, byte[] dst) {
        cipher.init(aesKey, mode);
        cipher.doFinal(src, (short) 0, keyLen, dst, (short) 0);
        Util.arrayCopy(dst, (short) 0, apdu.getBuffer(), (short) 0, keyLen);
        apdu.setOutgoingAndSend((short) 0, keyLen);
    }
}
