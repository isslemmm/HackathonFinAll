package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.BusinessMember;
import tn.mizan.backend.entity.Invitation;
import tn.mizan.backend.repository.BusinessMemberRepository;
import tn.mizan.backend.repository.InvitationRepository;
import tn.mizan.backend.repository.UserRepository;
import tn.mizan.backend.service.BusinessAccessService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@RestController
public class TeamController {
    public record MemberResponse(Integer id, Integer user_id, String full_name, String role, LocalDateTime joined_at, boolean is_me) {}
    public record InvitationResponse(Integer id, String email, String role, LocalDateTime expires_at, String token) {}
    public record InvitationPreview(String business_name, String invited_by, String role, LocalDateTime expires_at) {}
    public record InviteRequest(@NotBlank @Email String email, @NotBlank String role) {}
    public record RoleRequest(@NotBlank String role) {}
    public record TokenRequest(@NotBlank String token) {}
    private final BusinessAccessService access;
    private final BusinessMemberRepository members;
    private final InvitationRepository invitations;
    private final UserRepository users;
    public TeamController(BusinessAccessService access, BusinessMemberRepository members, InvitationRepository invitations, UserRepository users) {
        this.access = access; this.members = members; this.invitations = invitations; this.users = users;
    }

    @GetMapping("/api/businesses/me/members") @Transactional
    public ResponseEntity<?> members(@RequestHeader("X-Merchant-Id") Integer userId) {
        BusinessMember current = access.membership(userId); if (current == null) return ResponseEntity.notFound().build();
        List<MemberResponse> result = members.findByBusinessIdOrderByJoinedAtAsc(current.getBusiness().getId()).stream()
            .map(m -> new MemberResponse(m.getId(), m.getUser().getId(), m.getUser().getFullName(), m.getRole().name(), m.getJoinedAt(), m.getUser().getId().equals(userId))).toList();
        return ResponseEntity.ok(result);
    }

    @GetMapping("/api/businesses/me/invitations") @Transactional
    public ResponseEntity<?> invitations(@RequestHeader("X-Merchant-Id") Integer userId) {
        BusinessMember current = access.membership(userId); if (current == null) return ResponseEntity.notFound().build();
        if (current.getRole() != BusinessMember.Role.OWNER) return forbidden();
        return ResponseEntity.ok(invitations.findByBusinessIdOrderByExpiresAtAsc(current.getBusiness().getId()).stream()
            .filter(i -> i.getExpiresAt().isAfter(LocalDateTime.now())).map(this::toResponse).toList());
    }

    @PostMapping("/api/businesses/me/invitations") @Transactional
    public ResponseEntity<?> invite(@RequestHeader("X-Merchant-Id") Integer userId, @Valid @RequestBody InviteRequest request) {
        BusinessMember current = access.membership(userId); if (current == null) return ResponseEntity.notFound().build();
        if (current.getRole() != BusinessMember.Role.OWNER) return forbidden();
        BusinessMember.Role role = invitableRole(request.role()); if (role == null) return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body("Rôle invalide");
        String email = request.email().trim().toLowerCase(java.util.Locale.ROOT); Integer businessId = current.getBusiness().getId();
        var existingUser = users.findByEmail(email);
        if (existingUser.isPresent()) {
            BusinessMember existingMember = access.membership(existingUser.get().getId());
            if (existingMember != null) return conflict();
        }
        if (invitations.findByBusinessIdAndEmailIgnoreCase(businessId, email).filter(i -> i.getExpiresAt().isAfter(LocalDateTime.now())).isPresent()) return conflict();
        Invitation invitation = new Invitation(); invitation.setBusiness(current.getBusiness()); invitation.setInvitedBy(current.getUser());
        invitation.setEmail(email); invitation.setRole(role); invitation.setToken(UUID.randomUUID().toString()); invitation.setExpiresAt(LocalDateTime.now().plusDays(7));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(invitations.save(invitation)));
    }

    @DeleteMapping("/api/businesses/me/invitations/{id}") @Transactional
    public ResponseEntity<?> cancel(@RequestHeader("X-Merchant-Id") Integer userId, @PathVariable Integer id) {
        BusinessMember current = access.membership(userId); if (current == null) return ResponseEntity.notFound().build();
        if (current.getRole() != BusinessMember.Role.OWNER) return forbidden();
        Invitation invitation = invitations.findById(id).filter(i -> i.getBusiness().getId().equals(current.getBusiness().getId())).orElse(null);
        if (invitation == null) return ResponseEntity.notFound().build();
        invitations.delete(invitation); return ResponseEntity.noContent().build();
    }

    @PatchMapping("/api/businesses/me/members/{id}") @Transactional
    public ResponseEntity<?> changeRole(@RequestHeader("X-Merchant-Id") Integer userId, @PathVariable Integer id, @Valid @RequestBody RoleRequest request) {
        BusinessMember current = access.membership(userId); if (current == null) return ResponseEntity.notFound().build();
        if (current.getRole() != BusinessMember.Role.OWNER) return forbidden();
        BusinessMember.Role role = invitableRole(request.role()); if (role == null) return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body("Rôle invalide");
        BusinessMember member = members.findById(id).filter(m -> m.getBusiness().getId().equals(current.getBusiness().getId())).orElse(null);
        if (member == null || member.getRole() == BusinessMember.Role.OWNER) return ResponseEntity.notFound().build();
        member.setRole(role); return ResponseEntity.ok(new MemberResponse(member.getId(), member.getUser().getId(), member.getUser().getFullName(), role.name(), member.getJoinedAt(), member.getUser().getId().equals(userId)));
    }

    @DeleteMapping("/api/businesses/me/members/{id}") @Transactional
    public ResponseEntity<?> remove(@RequestHeader("X-Merchant-Id") Integer userId, @PathVariable Integer id) {
        BusinessMember current = access.membership(userId); if (current == null) return ResponseEntity.notFound().build();
        if (current.getRole() != BusinessMember.Role.OWNER) return forbidden();
        BusinessMember member = members.findById(id).filter(m -> m.getBusiness().getId().equals(current.getBusiness().getId())).orElse(null);
        if (member == null || member.getRole() == BusinessMember.Role.OWNER) return ResponseEntity.notFound().build();
        members.delete(member); return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/invitations/{token}") @Transactional(readOnly = true)
    public ResponseEntity<?> preview(@PathVariable String token) {
        Invitation invitation = active(token); if (invitation == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(new InvitationPreview(invitation.getBusiness().getName(), invitation.getInvitedBy().getFullName(), invitation.getRole().name(), invitation.getExpiresAt()));
    }

    @PostMapping("/api/invitations/accept") @Transactional
    public ResponseEntity<?> accept(@RequestHeader("X-Merchant-Id") Integer userId, @Valid @RequestBody TokenRequest request) {
        Invitation invitation = active(request.token()); if (invitation == null) return ResponseEntity.notFound().build();
        var user = users.findById(userId).orElse(null); if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!invitation.getEmail().equalsIgnoreCase(user.getEmail())) return forbidden();
        if (access.membership(userId) != null) return ResponseEntity.status(HttpStatus.CONFLICT).body(java.util.Map.of("code", "ALREADY_IN_BUSINESS"));
        BusinessMember member = new BusinessMember(); member.setBusiness(invitation.getBusiness()); member.setUser(user); member.setRole(invitation.getRole()); members.save(member);
        invitations.delete(invitation); return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/invitations/decline") @Transactional
    public ResponseEntity<?> decline(@RequestHeader("X-Merchant-Id") Integer userId, @Valid @RequestBody TokenRequest request) {
        Invitation invitation = active(request.token()); if (invitation == null) return ResponseEntity.notFound().build();
        var user = users.findById(userId).orElse(null); if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!invitation.getEmail().equalsIgnoreCase(user.getEmail())) return forbidden();
        invitations.delete(invitation); return ResponseEntity.noContent().build();
    }

    private Invitation active(String token) { return invitations.findByToken(token).filter(i -> i.getExpiresAt().isAfter(LocalDateTime.now())).orElse(null); }
    private InvitationResponse toResponse(Invitation i) { return new InvitationResponse(i.getId(), i.getEmail(), i.getRole().name(), i.getExpiresAt(), i.getToken()); }
    private BusinessMember.Role invitableRole(String role) { try { BusinessMember.Role value = BusinessMember.Role.valueOf(role.toUpperCase(java.util.Locale.ROOT)); return value == BusinessMember.Role.OWNER ? null : value; } catch (IllegalArgumentException e) { return null; } }
    private ResponseEntity<?> forbidden() { return ResponseEntity.status(HttpStatus.FORBIDDEN).body(java.util.Map.of("message", "Action réservée au propriétaire du commerce.")); }
    private ResponseEntity<?> conflict() { return ResponseEntity.status(HttpStatus.CONFLICT).body(java.util.Map.of("code", "ALREADY_MEMBER_OR_INVITED")); }
}
