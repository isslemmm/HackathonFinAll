package tn.mizan.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Merchant;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.MerchantRepository;
import tn.mizan.backend.repository.TransactionRepository;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

    public record TransactionRequest(
            @NotNull Transaction.Type type,
            @Positive long amountMillimes,
            String category,
            String description,
            @NotNull LocalDate date) {}

    public record TransactionResponse(Long id, Transaction.Type type, long amountMillimes,
                                      String category, String description,
                                      LocalDate date, Transaction.Status status) {
        static TransactionResponse from(Transaction t) {
            return new TransactionResponse(t.getId(), t.getType(), t.getAmountMillimes(),
                    t.getCategory(), t.getDescription(), t.getDate(), t.getStatus());
        }
    }

    private final TransactionRepository transactions;
    private final MerchantRepository merchants;

    public TransactionController(TransactionRepository transactions, MerchantRepository merchants) {
        this.transactions = transactions;
        this.merchants = merchants;
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestHeader("X-Merchant-Id") Long merchantId,
                                    @Valid @RequestBody TransactionRequest req) {
        Merchant m = merchants.findById(merchantId).orElse(null);
        if (m == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        }
        Transaction t = new Transaction();
        t.setMerchant(m);
        t.setType(req.type());
        t.setAmountMillimes(req.amountMillimes());
        t.setCategory(req.category());
        t.setDescription(req.description());
        t.setDate(req.date());
        t.setStatus(Transaction.Status.DECLAREE);
        transactions.save(t);
        return ResponseEntity.status(HttpStatus.CREATED).body(TransactionResponse.from(t));
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader("X-Merchant-Id") Long merchantId) {
        if (!merchants.existsById(merchantId)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        }
        List<TransactionResponse> out = transactions
                .findByMerchantIdOrderByDateDescIdDesc(merchantId)
                .stream().map(TransactionResponse::from).toList();
        return ResponseEntity.ok(out);
    }
}