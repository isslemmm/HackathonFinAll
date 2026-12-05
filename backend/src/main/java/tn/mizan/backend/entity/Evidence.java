package tn.mizan.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity @Table(name = "evidence", indexes = @Index(name = "idx_evidence_sha", columnList = "sha256"))
public class Evidence {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Integer id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "transaction_id", nullable = false) private Transaction transaction;
    @Column(name = "file_path", nullable = false, length = 255) private String filePath;
    @Column(name = "mime_type", nullable = false, length = 80) private String mimeType;
    @Column(nullable = false, length = 64) private String sha256;
    @Column(name = "uploaded_at", nullable = false, insertable = false, updatable = false) private LocalDateTime uploadedAt;
    public Integer getId() { return id; }
    public Transaction getTransaction() { return transaction; }
    public void setTransaction(Transaction transaction) { this.transaction = transaction; }
    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }
    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
    public LocalDateTime getUploadedAt() { return uploadedAt; }
}
