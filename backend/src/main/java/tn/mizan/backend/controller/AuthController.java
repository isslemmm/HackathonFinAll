package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Merchant;
import tn.mizan.backend.repository.MerchantRepository;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record RegisterRequest(
            @NotBlank String fullName,
            String activity,
            String phone,
            @NotBlank @Email String email,
            @NotBlank @Size(min = 6) String password) {}

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password) {}

    public record MerchantResponse(Long id, String fullName, String activity, String phone, String email) {
        static MerchantResponse from(Merchant m) {
            return new MerchantResponse(m.getId(), m.getFullName(), m.getActivity(), m.getPhone(), m.getEmail());
        }
    }

    private final MerchantRepository merchants;
    private final PasswordEncoder encoder;

    public AuthController(MerchantRepository merchants, PasswordEncoder encoder) {
        this.merchants = merchants;
        this.encoder = encoder;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest req) {
        if (merchants.existsByEmail(req.email())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body("Email déjà utilisé");
        }
        Merchant m = new Merchant();
        m.setFullName(req.fullName());
        m.setActivity(req.activity());
        m.setPhone(req.phone());
        m.setEmail(req.email());
        m.setPasswordHash(encoder.encode(req.password()));
        merchants.save(m);
        return ResponseEntity.status(HttpStatus.CREATED).body(MerchantResponse.from(m));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest req) {
        return merchants.findByEmail(req.email())
                .filter(m -> encoder.matches(req.password(), m.getPasswordHash()))
                .<ResponseEntity<?>>map(m -> ResponseEntity.ok(MerchantResponse.from(m)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Email ou mot de passe incorrect"));
    }
}