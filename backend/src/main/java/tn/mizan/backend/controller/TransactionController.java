package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.repository.UserRepository;
import tn.mizan.backend.service.BusinessAccessService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.math.BigDecimal;

@RestController @RequestMapping("/api/transactions")
public class TransactionController {
    public record TransactionRequest(@NotBlank String type, @NotNull @Positive Long amountMillimes,
        @NotBlank String category, String description, String rawInput, String inputMethod,
        LocalDate transactionDate, LocalDate date, Boolean allow_duplicates) {}
    public record TransactionResponse(Integer id, Transaction.Type type, long amountMillimes, String currency,
        String category, String description, String rawInput, Transaction.InputMethod inputMethod,
        Transaction.Provenance provenance, LocalDate transactionDate, LocalDateTime validatedAt, String recorded_by_name) {
        static TransactionResponse from(Transaction t) { return new TransactionResponse(t.getId(),t.getType(),t.getAmountMillimes(),t.getCurrency(),t.getCategory(),t.getDescription(),t.getRawInput(),t.getInputMethod(),t.getProvenance(),t.getTransactionDate(),t.getValidatedAt(),t.getRecordedBy() == null ? "Membre précédent" : t.getRecordedBy().getFullName()); }
    }
    private final TransactionRepository transactions;
    private final BusinessAccessService access;
    private final UserRepository users;
    public TransactionController(TransactionRepository transactions, BusinessAccessService access, UserRepository users) { this.transactions=transactions; this.access=access; this.users=users; }

    @PostMapping @Transactional
    public ResponseEntity<?> create(@RequestHeader("X-Merchant-Id") Integer userId, @Valid @RequestBody TransactionRequest req) {
        var membership=access.membership(userId);
        if (membership==null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        Business business=membership.getBusiness();
        Transaction.Type type;
        try { type=switch(req.type().toUpperCase(java.util.Locale.ROOT)) { case "REVENUE", "REVENU" -> Transaction.Type.REVENUE; case "EXPENSE", "DEPENSE" -> Transaction.Type.EXPENSE; default -> throw new IllegalArgumentException(); }; }
        catch (IllegalArgumentException ex) { return ResponseEntity.badRequest().body("Type de transaction invalide"); }
        String category=req.category().toUpperCase(java.util.Locale.ROOT);
        boolean validCategory=type==Transaction.Type.REVENUE
            ? List.of("SALES","SERVICES","OTHER_INCOME").contains(category)
            : List.of("STOCK_PURCHASE","RENT","UTILITIES","TRANSPORT","SALARIES","EQUIPMENT","TAXES_FEES","OTHER_EXPENSE").contains(category);
        if (!validCategory) return ResponseEntity.badRequest().body("Catégorie incompatible avec le type de transaction");
        Transaction.InputMethod inputMethod;
        try { inputMethod=req.inputMethod()==null?Transaction.InputMethod.MANUAL:Transaction.InputMethod.valueOf(req.inputMethod().toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException ex) { return ResponseEntity.badRequest().body("Mode de saisie invalide"); }
        LocalDate transactionDate=req.transactionDate()!=null?req.transactionDate():req.date();
        if(transactionDate==null) return ResponseEntity.badRequest().body("transactionDate est obligatoire");
        var duplicate = transactions.findByBusinessIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(business.getId()).stream()
            .filter(old -> old.getTransactionDate().equals(transactionDate) && old.getType() == type && old.getCategory().equals(category) && old.getAmountMillimes() == req.amountMillimes()).findFirst().orElse(null);
        if (duplicate != null && !Boolean.TRUE.equals(req.allow_duplicates())) {
            String amount = BigDecimal.valueOf(duplicate.getAmountMillimes(), 3).toPlainString();
            var warning = java.util.Map.of("index", 0, "existing_id", duplicate.getId(), "recorded_by_name", duplicate.getRecordedBy() == null ? "Membre précédent" : duplicate.getRecordedBy().getFullName(), "transaction_date", duplicate.getTransactionDate().toString(), "amount", amount);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(java.util.Map.of("code", "POSSIBLE_DUPLICATE", "duplicates", List.of(warning)));
        }
        Transaction t=new Transaction(); t.setBusiness(business); t.setRecordedBy(users.getReferenceById(userId)); t.setType(type); t.setCategory(category);
        t.setAmountMillimes(req.amountMillimes()); t.setDescription(req.description()); t.setRawInput(req.rawInput());
        t.setInputMethod(inputMethod); t.setTransactionDate(transactionDate); t.setProvenance(Transaction.Provenance.DECLAREE);
        t.setValidatedAt(LocalDateTime.now()); t.setDeletedAt(null);
        transactions.save(t);
        return ResponseEntity.status(HttpStatus.CREATED).body(TransactionResponse.from(t));
    }
    @GetMapping @Transactional
    public ResponseEntity<?> list(@RequestHeader("X-Merchant-Id") Integer userId, @RequestParam(required=false) String recorded_by) {
        var membership=access.membership(userId);
        if(membership==null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        var rows = membership.getRole() == tn.mizan.backend.entity.BusinessMember.Role.CONTRIBUTOR
            ? transactions.findByBusinessIdAndRecordedByIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(membership.getBusiness().getId(), userId)
            : transactions.findByBusinessIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(membership.getBusiness().getId());
        if (recorded_by != null && membership.getRole() != tn.mizan.backend.entity.BusinessMember.Role.CONTRIBUTOR) {
            if (recorded_by.equals("me")) rows = rows.stream().filter(t -> t.getRecordedBy() != null && t.getRecordedBy().getId().equals(userId)).toList();
            else { try { Integer recorder = Integer.valueOf(recorded_by); rows = rows.stream().filter(t -> t.getRecordedBy() != null && t.getRecordedBy().getId().equals(recorder)).toList(); } catch (NumberFormatException ignored) { return ResponseEntity.badRequest().body("Filtre de saisie invalide"); } }
        }
        return ResponseEntity.ok(rows.stream().map(TransactionResponse::from).toList());
    }
}
