package shelftap.server.member;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;

/** Maps {@link Member#cccd} to the encrypted column {@code cccd_enc}; Hibernate gets this bean from Spring, so the key is injected. */
@Component
@Converter
public class CccdConverter implements AttributeConverter<String, byte[]> {
    private final PiiCipher pii;

    public CccdConverter(PiiCipher pii) {
        this.pii = pii;
    }

    @Override
    public byte[] convertToDatabaseColumn(String cccd) {
        return pii.encrypt(cccd);
    }

    @Override
    public String convertToEntityAttribute(byte[] stored) {
        return pii.decrypt(stored);
    }
}
