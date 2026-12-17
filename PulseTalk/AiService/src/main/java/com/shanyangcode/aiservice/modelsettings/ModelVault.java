package com.shanyangcode.aiservice.modelsettings;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/** Redis only receives authenticated ciphertext. Its key binds the entry to one app and account. */
@Component
final class ModelVault {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    private final String configuredKey;
    private final Path localKey;
    private SecretKeySpec key;

    ModelVault(@Value("${PULSETALK_MODEL_MASTER_KEY:}") String configuredKey,
               @Value("${user.home}") String home) {
        this.configuredKey = configuredKey;
        this.localKey = Path.of(home, ".pulsetalk", "model-settings.key");
    }

    private synchronized SecretKeySpec key() throws IOException {
        if (key != null) return key;
        String encoded = configuredKey;
        if (encoded.isBlank()) {
            if (!Files.exists(localKey)) createLocalKey();
            encoded = Files.readString(localKey);
        }
        byte[] decoded = Base64.getDecoder().decode(encoded.strip());
        if (decoded.length != 32) throw new IOException("Invalid model master key");
        key = new SecretKeySpec(decoded, "AES");
        return key;
    }

    private void createLocalKey() throws IOException {
        Path dir = Files.createDirectories(localKey.getParent());
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String encoded = Base64.getEncoder().encodeToString(bytes);
        // Create once, without replacing a key belonging to a concurrent instance.
        try {
            if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
                Files.createFile(localKey, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(localKey);
            }
        } catch (FileAlreadyExistsException alreadyPresent) {
            return;
        }
        Files.writeString(localKey, encoded, StandardOpenOption.WRITE);
    }

    String seal(String account, ModelProfile profile) {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        String payload = String.join("\n", profile.provider(), profile.model(), profile.apiKey());
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, account, nonce)
                    .doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(nonce) + "." + Base64.getEncoder().encodeToString(encrypted);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot protect model settings");
        }
    }

    ModelProfile open(String account, String value) {
        try {
            String[] fields = value.split("\\.", 2);
            if (fields.length != 2) throw new GeneralSecurityException();
            byte[] nonce = Base64.getDecoder().decode(fields[0]);
            if (nonce.length != NONCE_BYTES) throw new GeneralSecurityException();
            byte[] plaintext = cipher(Cipher.DECRYPT_MODE, account, nonce)
                    .doFinal(Base64.getDecoder().decode(fields[1]));
            String[] parts = new String(plaintext, StandardCharsets.UTF_8).split("\n", -1);
            if (parts.length != 3) throw new GeneralSecurityException();
            return new ModelProfile(parts[0], parts[1], parts[2]);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot open model settings");
        }
    }

    private Cipher cipher(int mode, String account, byte[] nonce) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key(), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(account.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
