
package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.User;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.UserRepository;
import tn.mizan.backend.security.JwtService;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record RegisterRequest(
        @NotBlank @Size(max = 120) String fullName,
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 6, max = 72) String password,
        @NotBlank @Size(max = 120) String businessName,
        @NotBlank @Size(max = 60) String activityType,
        @NotBlank @Size(max = 60) String governorate,
        @Size(max = 60) String delegation,
        @NotNull @Min(1900) @Max(2100) Integer activityStartYear
    ) {}

    public record LoginRequest(
        @NotBlank @Email String email,
        @NotBlank String password
    ) {}

    public record AuthResponse(
        String token,
        Integer userId,
        Integer businessId,
        String fullName,
        String businessName,
        String email
    ) {
        static AuthResponse from(User u, Business b, String token) {
            return new AuthResponse(
                token,
                u.getId(),
                b.getId(),
                u.getFullName(),
                b.getName(),
                u.getEmail()
            );
        }
    }

    private final UserRepository users;
    private final BusinessRepository businesses;
    private final PasswordEncoder encoder;
    private final JwtService jwtService;

    public AuthController(
        UserRepository users,
        BusinessRepository businesses,
        PasswordEncoder encoder,
        JwtService jwtService
    ) {
        this.users = users;
        this.businesses = businesses;
        this.encoder = encoder;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    @Transactional
    public ResponseEntity<?> register(
        @Valid @RequestBody RegisterRequest req
    ) {
        if (users.existsByEmail(req.email())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body("Email déjà utilisé");
        }

        // Création de l'utilisateur
        User user = new User();
        user.setFullName(req.fullName());
        user.setEmail(req.email());
        user.setPasswordHash(encoder.encode(req.password()));
        user.setCreatedAt(LocalDateTime.now());

        users.save(user);

        // Création de l'entreprise
        Business business = new Business();
        business.setUser(user);
        business.setName(req.businessName());
        business.setActivityType(req.activityType());
        business.setGovernorate(req.governorate());
        business.setDelegation(req.delegation());
        business.setActivityStartYear(
            req.activityStartYear().shortValue()
        );
        business.setCreatedAt(LocalDateTime.now());

        businesses.save(business);

        // Génération du JWT
        String token = jwtService.generateToken(
            user.getId(),
            user.getEmail()
        );

        return ResponseEntity.status(HttpStatus.CREATED)
            .body(AuthResponse.from(user, business, token));
    }

    @PostMapping("/login")
    @Transactional(readOnly = true)
    public ResponseEntity<?> login(
        @Valid @RequestBody LoginRequest req
    ) {
        return users.findByEmail(req.email())
            .filter(u -> encoder.matches(
                req.password(),
                u.getPasswordHash()
            ))
            .flatMap(u -> businesses.findByUserId(u.getId())
                .map(b -> {
                    String token = jwtService.generateToken(
                        u.getId(),
                        u.getEmail()
                    );

                    return AuthResponse.from(u, b, token);
                })
            )
            .<ResponseEntity<?>>map(ResponseEntity::ok)
            .orElseGet(() ->
                ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Email ou mot de passe incorrect")
            );
    }
}
