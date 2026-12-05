package tn.mizan.backend.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.mizan.backend.entity.BusinessMember;
import tn.mizan.backend.repository.BusinessMemberRepository;
import tn.mizan.backend.service.BusinessAccessService;

@RestController
@RequestMapping("/api/businesses/me")
public class BusinessController {
    public record BusinessResponse(Integer id, String name, String my_role, long member_count) {}
    private final BusinessAccessService access;
    private final BusinessMemberRepository members;
    public BusinessController(BusinessAccessService access, BusinessMemberRepository members) { this.access = access; this.members = members; }

    @GetMapping @Transactional
    public ResponseEntity<?> current(@RequestHeader("X-Merchant-Id") Integer userId) {
        BusinessMember current = access.membership(userId);
        if (current == null) return ResponseEntity.notFound().build();
        var business = current.getBusiness();
        return ResponseEntity.ok(new BusinessResponse(business.getId(), business.getName(), current.getRole().name(), members.countByBusinessId(business.getId())));
    }
}
