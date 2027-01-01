import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.HexFormat;
import javax.smartcardio.*;

/** Host bai 5: nhap PIN, gui du lieu de ky, lay khoa cong khai va kiem tra chu ky. */
public class HostBai5 {
    static CardChannel channel;

    static byte[] send(CommandAPDU c) throws Exception {
        ResponseAPDU r = channel.transmit(c);
        if (r.getSW() != 0x9000) {
            throw new IllegalStateException(String.format("The tra loi %04X", r.getSW()));
        }
        return r.getData();
    }

    public static void main(String[] args) throws Exception {
        Card card = TerminalFactory.getDefault().terminals().list().get(0).connect("*");
        channel = card.getBasicChannel();
        send(new CommandAPDU(0x00, 0xA4, 0x04, 0x00, HexFormat.of().parseHex("11223344770005")));

        send(new CommandAPDU(0x80, 0x01, 0x00, 0x00, "1234".getBytes(StandardCharsets.US_ASCII)));
        byte[] data = "CT070132 Do Ngoc Huy".getBytes(StandardCharsets.UTF_8);
        byte[] sig = send(new CommandAPDU(0x80, 0x02, 0x00, 0x00, data, 256));
        byte[] n = send(new CommandAPDU(0x80, 0x04, 0x01, 0x00, 256));
        byte[] e = send(new CommandAPDU(0x80, 0x04, 0x02, 0x00, 256));

        PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new RSAPublicKeySpec(new BigInteger(1, n), new BigInteger(1, e)));
        Signature verifier = Signature.getInstance("SHA1withRSA");
        verifier.initVerify(key);
        verifier.update(data);
        System.out.println("Chu ky: " + HexFormat.of().formatHex(sig));
        System.out.println("Kiem tra chu ky: " + (verifier.verify(sig) ? "HOP LE" : "KHONG HOP LE"));

        data[0] ^= 1; // sua 1 bit du lieu
        verifier.initVerify(key);
        verifier.update(data);
        System.out.println("Du lieu bi sua : " + (verifier.verify(sig) ? "HOP LE" : "KHONG HOP LE"));
        card.disconnect(false);
    }
}
