package tn.mizan.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.Merchant;

import java.util.Optional;

public interface MerchantRepository extends JpaRepository<Merchant, Long> {
    Optional<Merchant> findByEmail(String email);
    boolean existsByEmail(String email);
}