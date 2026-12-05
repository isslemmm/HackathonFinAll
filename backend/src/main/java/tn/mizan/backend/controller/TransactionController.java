package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.security.MerchantIdentity;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@RestController @RequestMapping("/api/transactions")
public class TransactionController {
    public record TransactionRequest(@NotBlank String type, @NotNull @Positive Long amountMillimes,
        @NotBlank String category, String description, String rawInput, String inputMethod,
        LocalDate transactionDate, LocalDate date) {}
    public record TransactionResponse(Integer id, Transaction.Type type, long amountMillimes, String currency,
        String category, String description, String rawInput, Transaction.InputMethod inputMethod,
        Transaction.Provenance provenance, LocalDate transactionDate, LocalDateTime validatedAt) {
        static TransactionResponse from(Transaction t) { return new TransactionResponse(t.getId(),t.getType(),t.getAmountMillimes(),t.getCurrency(),t.getCategory(),t.getDescription(),t.getRawInput(),t.getInputMethod(),t.getProvenance(),t.getTransactionDate(),t.getValidatedAt()); }
    }
    private final TransactionRepository transactions;
    private final BusinessRepository businesses;
    public TransactionController(TransactionRepository transactions, BusinessRepository businesses) { this.transactions=transactions; this.businesses=businesses; }

    @PostMapping @Transactional
    public ResponseEntity<?> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TransactionRequest req) {
        Business business=businesses.findByUserId(MerchantIdentity.userId(jwt)).orElse(null);
        if (business==null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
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
        Transaction t=new Transaction(); t.setBusiness(business); t.setType(type); t.setCategory(category);
        t.setAmountMillimes(req.amountMillimes()); t.setDescription(req.description()); t.setRawInput(req.rawInput());
        t.setInputMethod(inputMethod); t.setTransactionDate(transactionDate); t.setProvenance(Transaction.Provenance.DECLAREE);
        t.setValidatedAt(LocalDateTime.now()); t.setDeletedAt(null);
        transactions.save(t);
        return ResponseEntity.status(HttpStatus.CREATED).body(TransactionResponse.from(t));
    }
    @GetMapping @Transactional(readOnly=true)
    public ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt) {
        Business business=businesses.findByUserId(MerchantIdentity.userId(jwt)).orElse(null);
        if(business==null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        return ResponseEntity.ok(transactions.findByBusinessIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(business.getId()).stream().map(TransactionResponse::from).toList());
    }
}
