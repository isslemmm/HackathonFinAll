package tn.mizan.backend.financial;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.repository.TransactionRepository.LedgerRow;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@Service
public class FinancialContextService {
    private static final ZoneId REPORTING_ZONE = ZoneId.of("Africa/Tunis");
    private static final long MAX_MILLIMES = 1_000_000_000_000_000L;
    private static final int MAX_OBSERVATIONS = 2_000;
    private static final Set<String> CATEGORIES = Set.of(
            "sales", "services", "other_income", "stock_purchases", "rent", "utilities", "transport",
            "payroll", "equipment", "taxes_fees", "other_expense"
    );
    private final BusinessRepository businesses;
    private final TransactionRepository transactions;

    public FinancialContextService(BusinessRepository businesses, TransactionRepository transactions) {
        this.businesses = businesses;
        this.transactions = transactions;
    }

    @Transactional(readOnly = true)
    public FinancialContext build(int userId, YearMonth requestedMonth, Integer historyMonths) {
        var business = businesses.findByUserId(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Merchant business not found"));
        LocalDate today = LocalDate.now(REPORTING_ZONE);
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth month = requestedMonth != null ? requestedMonth : currentMonth.minusMonths(1);
        int months = historyMonths != null ? historyMonths : 6;
        if (month.isAfter(currentMonth) || month.getYear() < 1900) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Month must be between 1900 and the current month");
        }
        boolean partial = month.equals(currentMonth);
        LocalDate end = month.equals(currentMonth) ? today : month.atEndOfMonth();
        var rows = transactions.findLedgerByBusinessAndPeriod(
                business.getId(), month.minusMonths(months).atDay(1), end
        );

        Map<YearMonth, MonthlyLedger> ledgers = new TreeMap<>();
        MonthlyLedger current = new MonthlyLedger();
        ledgers.put(month, current);
        List<FinancialContext.Observation> observations = new ArrayList<>();
        boolean includeObservations = rows.size() <= MAX_OBSERVATIONS;
        for (LedgerRow row : rows) {
            String category = category(row.getCategory());
            ledgers.computeIfAbsent(YearMonth.from(row.getDate()), ignored -> new MonthlyLedger()).add(row, category);
            if (includeObservations) {
                observations.add(new FinancialContext.Observation(
                        row.getDate(), row.getDirection() == Transaction.Type.REVENUE ? "revenue" : "expense",
                        category == null ? "uncategorized" : category, row.getAmountMillimes()));
            }
        }
        var history = ledgers.entrySet().stream().filter(entry -> !entry.getKey().equals(month))
                .map(entry -> entry.getValue().period(entry.getKey(), entry.getKey().atEndOfMonth(), false)).toList();
        String activity = business.getActivityType().strip();
        return new FinancialContext(new FinancialContext.Activity(activity.isEmpty() ? "unknown" : activity),
                "TND", current.period(month, end, partial), history, List.copyOf(observations));
    }

    private static String category(String raw) {
        if (raw == null) {
            return null;
        }
        String code = switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "stock_purchase", "stock" -> "stock_purchases";
            case "salaries" -> "payroll";
            default -> raw.strip().toLowerCase(Locale.ROOT);
        };
        return CATEGORIES.contains(code) ? code : null;
    }

    private static ResponseStatusException invalidLedger() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Ledger values cannot be analyzed");
    }

    private static long addMillimes(long total, long amount) {
        if (amount < 0 || amount > MAX_MILLIMES - total) {
            throw invalidLedger();
        }
        return total + amount;
    }

    private static final class MonthlyLedger {
        private long revenue;
        private long expenses;
        private int count;
        private int documented;
        private final Map<String, Long> breakdown = new LinkedHashMap<>();
        private LocalDate first;
        private LocalDate last;
        private int interiorGap;

        private void add(LedgerRow row, String category) {
            if (!"TND".equals(row.getCurrency()) || row.getDirection() == null) {
                throw invalidLedger();
            }
            long amount = row.getAmountMillimes();
            switch (row.getDirection()) {
                case REVENUE -> revenue = addMillimes(revenue, amount);
                case EXPENSE -> {
                    expenses = addMillimes(expenses, amount);
                    if (category != null) {
                        breakdown.merge(category, amount, FinancialContextService::addMillimes);
                    }
                }
            }
            count++;
            if (row.getDocumented()) {
                documented++;
            }
            if (first == null) {
                first = row.getDate();
            }
            if (last != null) {
                interiorGap = Math.max(interiorGap, daysBetween(last, row.getDate()) - 1);
            }
            last = row.getDate();
        }

        private FinancialContext.LedgerPeriod period(YearMonth month, LocalDate end, boolean partial) {
            LocalDate start = month.atDay(1);
            int gap = first == null ? daysBetween(start, end) + 1
                    : Math.max(interiorGap, Math.max(daysBetween(start, first), daysBetween(last, end)));
            return new FinancialContext.LedgerPeriod(new FinancialContext.Period(start, end, "month"),
                    revenue, expenses, partial ? "partial" : "unknown", "complete",
                    breakdown, count, documented, gap);
        }

        private static int daysBetween(LocalDate first, LocalDate last) {
            return (int) ChronoUnit.DAYS.between(first, last);
        }
    }
}
