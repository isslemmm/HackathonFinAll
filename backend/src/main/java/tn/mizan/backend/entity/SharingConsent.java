package tn.mizan.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity @Table(name = "sharing_consents")
public class SharingConsent {
    public enum SharingMethod { DOWNLOAD, LINK, QR }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Integer id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "financial_profile_id", nullable = false) private FinancialProfile financialProfile;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "user_id", nullable = false) private User user;
    @Column(name = "recipient_label", nullable = false, length = 120) private String recipientLabel;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private SharingMethod method;
    @Column(name = "token_hash", unique = true, length = 64) private String tokenHash;
    @Column(name = "granted_at", nullable = false, insertable = false, updatable = false) private LocalDateTime grantedAt;
    @Column(name = "expires_at") private LocalDateTime expiresAt;
    @Column(name = "revoked_at") private LocalDateTime revokedAt;
    public Integer getId() { return id; }
    public FinancialProfile getFinancialProfile() { return financialProfile; }
    public void setFinancialProfile(FinancialProfile financialProfile) { this.financialProfile = financialProfile; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public String getRecipientLabel() { return recipientLabel; }
    public void setRecipientLabel(String recipientLabel) { this.recipientLabel = recipientLabel; }
    public SharingMethod getMethod() { return method; }
    public void setMethod(SharingMethod method) { this.method = method; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public LocalDateTime getGrantedAt() { return grantedAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public void setRevokedAt(LocalDateTime revokedAt) { this.revokedAt = revokedAt; }
}
