package tn.mizan.backend.service;

import java.io.IOException;

public interface FinancialPassportStorage {
    StoredPdf store(Integer businessId, byte[] pdfBytes) throws IOException;
    byte[] read(String relativePath) throws IOException;
    void delete(String relativePath) throws IOException;

    record StoredPdf(String relativePath, String sha256) {}
}
