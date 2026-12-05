package tn.mizan.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "business_invitations", uniqueConstraints = @UniqueConstraint(name = "uk_business_invitation_token", columnNames = "token"))
public class Invitation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Integer id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "business_id", nullable = false, foreignKey = @ForeignKey(name = "fk_invitation_business")) private Business business;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "invited_by_user_id", nullable = false, foreignKey = @ForeignKey(name = "fk_invitation_user")) private User invitedBy;
    @Column(nullable = false, length = 255) private String email;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private BusinessMember.Role role;
    @Column(nullable = false, unique = true, length = 80) private String token;
    @Column(name = "expires_at", nullable = false) private LocalDateTime expiresAt;
    public Integer getId() { return id; }
    public Business getBusiness() { return business; }
    public void setBusiness(Business business) { this.business = business; }
    public User getInvitedBy() { return invitedBy; }
    public void setInvitedBy(User invitedBy) { this.invitedBy = invitedBy; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public BusinessMember.Role getRole() { return role; }
    public void setRole(BusinessMember.Role role) { this.role = role; }
    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
}
