package tn.mizan.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "business_members", uniqueConstraints = @UniqueConstraint(name = "uk_business_members_user", columnNames = "user_id"))
public class BusinessMember {
    public enum Role { OWNER, PARTNER, CONTRIBUTOR }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Integer id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "business_id", nullable = false, foreignKey = @ForeignKey(name = "fk_member_business")) private Business business;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "user_id", nullable = false, foreignKey = @ForeignKey(name = "fk_member_user")) private User user;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Role role;
    @Column(name = "joined_at", nullable = false) private LocalDateTime joinedAt = LocalDateTime.now();
    public Integer getId() { return id; }
    public Business getBusiness() { return business; }
    public void setBusiness(Business business) { this.business = business; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }
    public LocalDateTime getJoinedAt() { return joinedAt; }
}
