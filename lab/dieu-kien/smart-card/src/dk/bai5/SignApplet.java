package dk.bai5;

import javacard.framework.*;
import javacard.security.*;

/**
 * Bai 5: PIN, ky so RSA, xuat khoa cong khai. CLA 80.
 * INS 01: xac thuc PIN (4 chu so).      INS 02: ky du lieu (can PIN).
 * INS 03: so lan thu PIN con lai.       INS 04: khoa cong khai, P1 = 01 modulus, 02 exponent.
 * Khong co lenh nao doc khoa rieng.
 */
public class SignApplet extends Applet {

    private static final byte INS_VERIFY_PIN = (byte) 0x01;
    private static final byte INS_SIGN = (byte) 0x02;
    private static final byte INS_TRIES = (byte) 0x03;
    private static final byte INS_PUBLIC_KEY = (byte) 0x04;

    private static final byte MAX_TRIES = 3;
    private static final byte PIN_LENGTH = 4;

    private final OwnerPIN pin; // bo dem so lan sai nam trong EEPROM
    private final KeyPair keyPair;
    private final Signature signature;

    private SignApplet() {
        pin = new OwnerPIN(MAX_TRIES, PIN_LENGTH);
        pin.update(new byte[] { '1', '2', '3', '4' }, (short) 0, PIN_LENGTH);
        // Sinh khoa MOT LAN khi cai dat; khoa nam trong EEPROM nen reset khong sinh lai.
        keyPair = new KeyPair(KeyPair.ALG_RSA, KeyBuilder.LENGTH_RSA_1024);
        keyPair.genKeyPair();
        signature = Signature.getInstance(Signature.ALG_RSA_SHA_PKCS1, false);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new SignApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void deselect() {
        pin.reset(); // bo chon applet thi phai nhap PIN lai
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            return;
        }
        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_VERIFY_PIN:
                verifyPin(apdu, buf);
                break;
            case INS_SIGN:
                sign(apdu, buf);
                break;
            case INS_TRIES:
                buf[0] = pin.getTriesRemaining();
                apdu.setOutgoingAndSend((short) 0, (short) 1);
                break;
            case INS_PUBLIC_KEY:
                sendPublicKey(apdu, buf);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    private void verifyPin(APDU apdu, byte[] buf) {
        if (pin.getTriesRemaining() == 0) {
            ISOException.throwIt((short) 0x6983); // the da khoa
        }
        if (apdu.setIncomingAndReceive() != PIN_LENGTH) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        if (!pin.check(buf, ISO7816.OFFSET_CDATA, PIN_LENGTH)) {
            // 63 Cx: sai PIN, con x lan thu
            ISOException.throwIt((short) (0x63C0 + pin.getTriesRemaining()));
        }
    }

    private void sign(APDU apdu, byte[] buf) {
        if (!pin.isValidated()) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED); // 69 82
        }
        signature.init(keyPair.getPrivate(), Signature.MODE_SIGN);
        short got = apdu.setIncomingAndReceive();
        if (got == 0) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        while (got > 0) {
            signature.update(buf, ISO7816.OFFSET_CDATA, got);
            got = apdu.receiveBytes(ISO7816.OFFSET_CDATA);
        }
        short len = signature.sign(buf, (short) 0, (short) 0, buf, (short) 0);
        apdu.setOutgoingAndSend((short) 0, len);
    }

    private void sendPublicKey(APDU apdu, byte[] buf) {
        RSAPublicKey key = (RSAPublicKey) keyPair.getPublic();
        short len = 0;
        if (buf[ISO7816.OFFSET_P1] == 1) {
            len = key.getModulus(buf, (short) 0);
            // jCardSim tra them byte 00 o dau; bo di de luon duoc 128 byte.
            if (len == (short) 129 && buf[0] == 0) {
                Util.arrayCopyNonAtomic(buf, (short) 1, buf, (short) 0, (short) 128);
                len = 128;
            }
        } else if (buf[ISO7816.OFFSET_P1] == 2) {
            len = key.getExponent(buf, (short) 0);
        } else {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
        apdu.setOutgoingAndSend((short) 0, len);
    }
}
