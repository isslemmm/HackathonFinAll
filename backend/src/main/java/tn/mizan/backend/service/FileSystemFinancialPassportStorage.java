package tn.mizan.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class FileSystemFinancialPassportStorage implements FinancialPassportStorage {
    private final Path storageRoot;

    public FileSystemFinancialPassportStorage(
            @Value("${mizan.storage.path:./storage/financial-passports}") String storagePath) {
        this.storageRoot = Path.of(storagePath).toAbsolutePath().normalize();
    }

    @Override
    public StoredPdf store(Integer businessId, byte[] pdfBytes) throws IOException {
        if (businessId == null || businessId <= 0) throw new IllegalArgumentException("businessId must be positive");
        if (pdfBytes == null || pdfBytes.length == 0) throw new IllegalArgumentException("PDF content cannot be empty");

        String fileName = UUID.randomUUID() + ".pdf";
        Path businessDirectory = storageRoot.resolve(businessId.toString()).normalize();
        if (!businessDirectory.startsWith(storageRoot)) throw new IOException("Invalid business storage path");
        Files.createDirectories(businessDirectory);

        Path target = businessDirectory.resolve(fileName);
        String relativePath = businessId + "/" + fileName;
        if (relativePath.length() > 255) throw new IOException("Generated PDF path exceeds the database limit");
        Path temporary = Files.createTempFile(businessDirectory, "." + UUID.randomUUID(), ".tmp");
        boolean moved = false;
        try {
            Files.write(temporary, pdfBytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, target);
            }
            moved = true;
            String sha256 = sha256(Files.readAllBytes(target));
            return new StoredPdf(relativePath, sha256);
        } catch (IOException | RuntimeException ex) {
            if (moved) Files.deleteIfExists(target);
            throw ex;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @Override
    public byte[] read(String relativePath) throws IOException {
        Path relative = validateRelativePath(relativePath);
        Path normalizedRoot = storageRoot.toAbsolutePath().normalize();
        Path target = normalizedRoot.resolve(relative).normalize();
        if (!target.startsWith(normalizedRoot)) throw new IOException("PDF path escapes the storage directory");

        Path realRoot = normalizedRoot.toRealPath();
        Path realTarget = target.toRealPath();
        if (!realTarget.startsWith(realRoot)) throw new IOException("PDF path resolves outside the storage directory");
        if (!Files.isRegularFile(realTarget)) throw new IOException("PDF file is not a regular file");
        return Files.readAllBytes(realTarget);
    }

    @Override
    public void delete(String relativePath) throws IOException {
        if (relativePath == null || relativePath.isBlank()) return;
        Path relative = validateRelativePath(relativePath);
        Path target = storageRoot.resolve(relative).normalize();
        if (!target.startsWith(storageRoot)) throw new IOException("Refusing to delete a path outside financial passport storage");
        Files.deleteIfExists(target);
    }

    private static Path validateRelativePath(String relativePath) throws IOException {
        if (relativePath == null || relativePath.isBlank()) throw new IOException("PDF path is required");
        String portablePath = relativePath.replace('\\', '/');
        for (String segment : portablePath.split("/")) {
            if (segment.equals("..")) throw new IOException("Path traversal is not allowed");
        }
        Path relative;
        try {
            relative = Path.of(relativePath);
        } catch (RuntimeException ex) {
            throw new IOException("Invalid relative PDF path", ex);
        }
        if (relative.isAbsolute()) throw new IOException("Absolute PDF paths are not allowed");
        Path normalized = relative.normalize();
        if (normalized.toString().isBlank() || normalized.startsWith(".."))
            throw new IOException("Path traversal is not allowed");
        return normalized;
    }

    private static String sha256(byte[] bytes) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 is unavailable", ex);
        }
    }
}
