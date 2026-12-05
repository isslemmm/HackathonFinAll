package tn.mizan.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import tn.mizan.backend.entity.Transaction;

import java.util.List;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findByMerchantIdOrderByDateDescIdDesc(Long merchantId);

    @Query("select coalesce(sum(t.amountMillimes), 0) from Transaction t " +
           "where t.merchant.id = :merchantId and t.type = :type")
    long sumByMerchantAndType(Long merchantId, Transaction.Type type);
}