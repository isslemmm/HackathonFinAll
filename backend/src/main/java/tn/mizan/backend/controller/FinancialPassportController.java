package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.dto.ApiErrorResponse;
import tn.mizan.backend.dto.FinancialPassportGenerationRequest;
import tn.mizan.backend.dto.FinancialPassportGenerationResponse;
import tn.mizan.backend.dto.FinancialPassportHistoryResponse;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.FinancialProfile;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.FinancialProfileRepository;
import tn.mizan.backend.service.FinancialPassportGenerationService;
import tn.mizan.backend.service.FinancialPassportStorage;
import tn.mizan.backend.service.FinancialPassportPdfService.RendererUnavailableException;

import java.io.IOException;
import java.security.Principal;
import java.nio.file.NoSuchFileException;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/financial-passports")
public class FinancialPassportController {
    private final BusinessRepository businesses;
    private final FinancialProfileRepository profiles;
    private final FinancialPassportGenerationService generationService;
    private final FinancialPassportStorage storage;

    public FinancialPassportController(BusinessRepository businesses,
                                       FinancialProfileRepository profiles,
                                       FinancialPassportGenerationService generationService,
                                       FinancialPassportStorage storage) {
        this.businesses = businesses;
        this.profiles = profiles;
        this.generationService = generationService;
        this.storage = storage;
    }

    /** The authenticated JWT subject is users.id, not businesses.id. */
    @PostMapping
    public ResponseEntity<?> generate(Principal principal,
                                      @Valid @RequestBody FinancialPassportGenerationRequest request) {
        Integer userId = authenticatedUserId(principal);
        if (userId == null) return unauthorized();
        Business business = businesses.findByUserId(userId).orElse(null);
        if (business == null) return unauthorized();
        LocalDate start = request.periodStart();
        LocalDate end = request.periodEnd();
        if (start == null || end == null || start.isAfter(end)) {
            return ResponseEntity.badRequest().body(new ApiErrorResponse("Période invalide"));
        }
        try {
            FinancialProfile profile = generationService.generate(business.getId(), start, end);
            return ResponseEntity.status(HttpStatus.CREATED).body(FinancialPassportGenerationResponse.from(profile));
        } catch (RendererUnavailableException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ApiErrorResponse(ex.getMessage()));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ApiErrorResponse("Impossible de générer le passeport financier"));
        }
    }

    @GetMapping
    public ResponseEntity<?> history(Principal principal) {
        Integer userId = authenticatedUserId(principal);
        if (userId == null) return unauthorized();
        Business business = businesses.findByUserId(userId).orElse(null);
        if (business == null) return unauthorized();
        try {
            List<FinancialPassportHistoryResponse> response = profiles
                    .findByBusinessIdOrderByGeneratedAtDesc(business.getId()).stream()
                    .map(FinancialPassportHistoryResponse::from).toList();
            return ResponseEntity.ok(response);
        } catch (RuntimeException ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ApiErrorResponse("Impossible de récupérer l’historique des passeports"));
        }
    }

    @GetMapping("/{profileId}/pdf")
    public ResponseEntity<?> download(Principal principal,
                                      @PathVariable Integer profileId) {
        Integer userId = authenticatedUserId(principal);
        if (userId == null) return unauthorized();
        Business business = businesses.findByUserId(userId).orElse(null);
        if (business == null) return unauthorized();
        FinancialProfile profile = profiles.findByIdAndBusiness_Id(profileId, business.getId()).orElse(null);
        if (profile == null) return ResponseEntity.notFound().build();
        try {
            byte[] pdf = storage.read(profile.getPdfPath());
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDisposition(ContentDisposition.attachment()
                    .filename("MIZAN-Financial-Passport-" + profileId + ".pdf").build());
            return ResponseEntity.ok().headers(headers).body(pdf);
        } catch (NoSuchFileException ex) {
            return ResponseEntity.notFound().build();
        } catch (IOException ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ApiErrorResponse("Impossible de lire le fichier du passeport"));
        }
    }

    private static Integer authenticatedUserId(Principal principal) {
        if (principal == null) return null;
        try {
            int userId = Integer.parseInt(principal.getName());
            return userId > 0 ? userId : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
    private static ResponseEntity<ApiErrorResponse> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiErrorResponse("Commerce introuvable pour cet utilisateur"));
    }
}
