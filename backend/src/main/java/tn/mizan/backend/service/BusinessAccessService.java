package tn.mizan.backend.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.BusinessMember;
import tn.mizan.backend.repository.BusinessMemberRepository;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.UserRepository;

@Service
public class BusinessAccessService {
    private final BusinessMemberRepository members;
    private final BusinessRepository businesses;
    private final UserRepository users;
    public BusinessAccessService(BusinessMemberRepository members, BusinessRepository businesses, UserRepository users) { this.members = members; this.businesses = businesses; this.users = users; }

    @Transactional
    public BusinessMember membership(Integer userId) {
        var current = members.findByUserId(userId);
        if (current.isPresent()) return current.get();
        Business owned = businesses.findByUserId(userId).orElse(null);
        if (owned == null) return null;
        BusinessMember owner = new BusinessMember(); owner.setBusiness(owned); owner.setUser(users.getReferenceById(userId)); owner.setRole(BusinessMember.Role.OWNER);
        return members.save(owner);
    }
}
