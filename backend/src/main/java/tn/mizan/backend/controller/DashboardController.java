package tn.mizan.backend.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.security.MerchantIdentity;

@RestController @RequestMapping("/api/dashboard")
public class DashboardController {
    public record DashboardResponse(long totalRevenusMillimes,long totalDepensesMillimes,long fluxNetMillimes) {}
    private final TransactionRepository transactions;
    private final BusinessRepository businesses;
    public DashboardController(TransactionRepository transactions,BusinessRepository businesses) { this.transactions=transactions; this.businesses=businesses; }
    @GetMapping
    public ResponseEntity<?> get(@AuthenticationPrincipal Jwt jwt) {
        var business=businesses.findByUserId(MerchantIdentity.userId(jwt)).orElse(null);
        if(business==null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Commerçant inconnu");
        long rev=transactions.sumByBusinessAndType(business.getId(),Transaction.Type.REVENUE);
        long dep=transactions.sumByBusinessAndType(business.getId(),Transaction.Type.EXPENSE);
        return ResponseEntity.ok(new DashboardResponse(rev,dep,rev-dep));
    }
}
