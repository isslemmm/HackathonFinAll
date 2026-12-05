package tn.mizan.backend.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.User;
import java.util.Optional;
public interface UserRepository extends JpaRepository<User, Integer> {
    Optional<User> findByEmail(String email);
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmail(String email);
    boolean existsByEmailIgnoreCase(String email);
}
