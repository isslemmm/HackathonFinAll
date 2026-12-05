package tn.mizan.backend.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.MerchantRepository;
import tn.mizan.backend.repository.TransactionRepository;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    public record DashboardResponse(long totalRevenusMillimes,
                                    long totalDepensesMillimes,
                                    long fluxNetMillimes) {}

    private final TransactionRepository transactions;
    private final MerchantRepository merchants;

    public DashboardController(TransactionRepository transactions, MerchantRepository merchants) {
        this.transactions = transactions;
        this.merchants = merchants;
    }

    @GetMapping
    public ResponseEntity<?> get(@RequestHeader("X-Merchant-Id") Long merchantId) {
        if (!merchants.existsById(merchantId)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        }
        long rev = transactions.sumByMerchantAndType(merchantId, Transaction.Type.REVENU);
        long dep = transactions.sumByMerchantAndType(merchantId, Transaction.Type.DEPENSE);
        return ResponseEntity.ok(new DashboardResponse(rev, dep, rev - dep));
    }
}