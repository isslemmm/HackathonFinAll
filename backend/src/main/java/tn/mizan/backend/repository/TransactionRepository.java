package tn.mizan.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import tn.mizan.backend.entity.Transaction;
import java.time.LocalDate;
import java.util.List;

public interface TransactionRepository extends JpaRepository<Transaction, Integer> {
    List<Transaction> findByBusinessIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(Integer businessId);
    @Query("select coalesce(sum(t.amountMillimes), 0) from Transaction t where t.business.id = :businessId and t.type = :type and t.deletedAt is null")
    long sumByBusinessAndType(Integer businessId, Transaction.Type type);
    @Query("select t from Transaction t where t.business.id = :businessId and t.deletedAt is null and t.transactionDate between :start and :end order by t.transactionDate desc, t.id desc")
    List<Transaction> findActiveByBusinessAndPeriod(Integer businessId, LocalDate start, LocalDate end);
    interface LedgerRow {
        LocalDate getDate();
        Transaction.Type getDirection();
        String getCategory();
        long getAmountMillimes();
        String getCurrency();
        boolean getDocumented();
    }

    @Query("""
        select t.transactionDate as date, t.type as direction, t.category as category,
               t.amountMillimes as amountMillimes, t.currency as currency,
               case when exists (select 1 from Evidence e where e.transaction.id = t.id)
                    then true else false end as documented
        from Transaction t
        where t.business.id = :businessId and t.deletedAt is null
          and t.transactionDate between :start and :end
        order by t.transactionDate, t.id
        """)
    List<LedgerRow> findLedgerByBusinessAndPeriod(Integer businessId, LocalDate start, LocalDate end);

    @Query("select t.category, coalesce(sum(t.amountMillimes), 0) from Transaction t where t.business.id = :businessId and t.deletedAt is null group by t.category")
    List<Object[]> sumByCategory(Integer businessId);
    @Query("select count(t) from Transaction t where t.business.id = :businessId and t.deletedAt is null and t.provenance = :provenance")
    long countByProvenance(Integer businessId, Transaction.Provenance provenance);
    @Query("select count(distinct t.transactionDate) from Transaction t where t.business.id = :businessId and t.deletedAt is null")
    long countDocumentedDays(Integer businessId);
}
