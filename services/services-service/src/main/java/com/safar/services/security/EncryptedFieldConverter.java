package com.safar.services.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;

/** JPA converter: AES-256-GCM encrypts a String column at rest. Use with @Convert. */
@Converter
@Component
public class EncryptedFieldConverter implements AttributeConverter<String, String> {

    private final AES256Encryptor encryptor;

    public EncryptedFieldConverter(AES256Encryptor encryptor) {
        this.encryptor = encryptor;
    }

    @Override
    public String convertToDatabaseColumn(String plaintext) {
        return encryptor.encrypt(plaintext);
    }

    @Override
    public String convertToEntityAttribute(String ciphertext) {
        return encryptor.decrypt(ciphertext);
    }
}
