package tn.mizan.backend.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.service.BusinessAccessService;

@RestController @RequestMapping("/api/dashboard")
public class DashboardController {
    public record DashboardResponse(long totalRevenusMillimes,long totalDepensesMillimes,long fluxNetMillimes) {}
    private final TransactionRepository transactions;
    private final BusinessAccessService access;
    public DashboardController(TransactionRepository transactions, BusinessAccessService access) { this.transactions=transactions; this.access=access; }
    @GetMapping
    public ResponseEntity<?> get(@RequestHeader("X-Merchant-Id") Integer userId) {
        var member=access.membership(userId);
        if(member==null) return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Aucun commerce associé à ce compte");
        if(member.getRole()==tn.mizan.backend.entity.BusinessMember.Role.CONTRIBUTOR) return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Accès au tableau de bord réservé aux propriétaires et associés");
        var business=member.getBusiness();
        long rev=transactions.sumByBusinessAndType(business.getId(),Transaction.Type.REVENUE);
        long dep=transactions.sumByBusinessAndType(business.getId(),Transaction.Type.EXPENSE);
        return ResponseEntity.ok(new DashboardResponse(rev,dep,rev-dep));
    }
}
