package tn.mizan.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityNotFoundException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.FinancialProfile;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.FinancialProfileRepository;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Objects;

@Service
public class FinancialPassportGenerationService {
    public static final String ENGINE_VERSION = "1.0.0";

    private final BusinessRepository businesses;
    private final FinancialEngineService financialEngine;
    private final FinancialPassportPdfService pdfService;
    private final FinancialPassportStorage storage;
    private final FinancialProfileRepository profiles;
    private final ObjectMapper objectMapper;

    public FinancialPassportGenerationService(BusinessRepository businesses,
                                              FinancialEngineService financialEngine,
                                              FinancialPassportPdfService pdfService,
                                              FinancialPassportStorage storage,
                                              FinancialProfileRepository profiles,
                                              ObjectMapper objectMapper) {
        this.businesses = businesses;
        this.financialEngine = financialEngine;
        this.pdfService = pdfService;
        this.storage = storage;
        this.profiles = profiles;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public FinancialProfile generate(Integer businessId, LocalDate periodStart, LocalDate periodEnd) {
        validate(businessId, periodStart, periodEnd);
        Business business = businesses.findById(businessId)
                .orElseThrow(() -> new EntityNotFoundException("Business not found: " + businessId));
        FinancialSummary summary = Objects.requireNonNull(
                financialEngine.calculate(businessId, periodStart, periodEnd), "FinancialEngine returned no summary");
        if (!businessId.equals(summary.businessId())
                || !periodStart.equals(summary.periodStart()) || !periodEnd.equals(summary.periodEnd())) {
            throw new IllegalStateException("FinancialEngine summary does not match the requested business and period");
        }
        summary = comparisonForEightMonthReport(businessId, periodStart, periodEnd, summary);

        LocalDateTime generatedAt = LocalDateTime.now(ZoneId.of("Africa/Tunis"));
        byte[] pdf = Objects.requireNonNull(pdfService.generate(business, summary, generatedAt), "PDF generator returned no bytes");
        validatePdf(pdf);
        FinancialPassportStorage.StoredPdf stored;
        try {
            stored = storage.store(businessId, pdf);
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to store Financial Passport PDF", ex);
        }

        registerRollbackCleanup(stored.relativePath());
        try {
            FinancialProfile profile = new FinancialProfile();
            profile.setBusiness(business);
            profile.setPeriodStart(periodStart);
            profile.setPeriodEnd(periodEnd);
            profile.setMetricsFromNode(objectMapper.valueToTree(summary));
            profile.setEngineVersion(ENGINE_VERSION);
            profile.setPdfPath(stored.relativePath());
            profile.setPdfSha256(stored.sha256());
            profile.setGeneratedAt(generatedAt);
            return profiles.saveAndFlush(profile);
        } catch (RuntimeException ex) {
            deleteQuietly(stored.relativePath(), ex);
            throw ex;
        }
    }

    /** For the standard eight full-month M4 report, compare its latest four months with its first four. */
    private FinancialSummary comparisonForEightMonthReport(Integer businessId, LocalDate start, LocalDate end,
                                                             FinancialSummary fullPeriod) {
        YearMonth first = YearMonth.from(start);
        YearMonth last = YearMonth.from(end);
        if (!start.equals(first.atDay(1)) || !end.equals(last.atEndOfMonth())
                || first.until(last, java.time.temporal.ChronoUnit.MONTHS) != 7) {
            return fullPeriod;
        }
        LocalDate currentHalfStart = first.plusMonths(4).atDay(1);
        FinancialSummary currentHalf = financialEngine.calculate(businessId, currentHalfStart, end);
        if (currentHalf == null || currentHalf.periodComparison() == null
                || !businessId.equals(currentHalf.businessId())
                || !currentHalfStart.equals(currentHalf.periodStart()) || !end.equals(currentHalf.periodEnd())) {
            throw new IllegalStateException("FinancialEngine did not return the expected four-month comparison snapshot");
        }
        return new FinancialSummary(fullPeriod.businessId(), fullPeriod.periodStart(), fullPeriod.periodEnd(),
                fullPeriod.totalRevenueMillimes(), fullPeriod.totalExpenseMillimes(), fullPeriod.netFlowMillimes(),
                fullPeriod.transactionCount(), fullPeriod.revenueCount(), fullPeriod.expenseCount(),
                fullPeriod.revenueByCategoryMillimes(), fullPeriod.expenseByCategoryMillimes(), fullPeriod.byProvenance(),
                fullPeriod.monthlySummaries(), currentHalf.periodComparison());
    }

    private static void validatePdf(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            if (document.getNumberOfPages() == 0) {
                throw new IllegalStateException("PDF generator returned a document without pages");
            }
        } catch (IOException ex) {
            throw new IllegalStateException("PDF generator returned invalid PDF bytes", ex);
        }
    }

    private static void validate(Integer businessId, LocalDate periodStart, LocalDate periodEnd) {
        if (businessId == null || businessId <= 0) throw new IllegalArgumentException("businessId must be positive");
        Objects.requireNonNull(periodStart, "periodStart is required");
        Objects.requireNonNull(periodEnd, "periodEnd is required");
        if (periodStart.isAfter(periodEnd)) throw new IllegalArgumentException("periodStart must not be after periodEnd");
    }

    private void registerRollbackCleanup(String relativePath) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) deleteQuietly(relativePath, null);
            }
        });
    }

    private void deleteQuietly(String relativePath, RuntimeException originalFailure) {
        try {
            storage.delete(relativePath);
        } catch (IOException cleanupFailure) {
            if (originalFailure != null) originalFailure.addSuppressed(cleanupFailure);
        }
    }
}
