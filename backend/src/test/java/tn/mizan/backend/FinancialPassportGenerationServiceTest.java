package tn.mizan.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.FinancialProfile;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.FinancialProfileRepository;
import tn.mizan.backend.service.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FinancialPassportGenerationServiceTest {
    private static final Integer BUSINESS_ID = 27;
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 1, 31);
    private static final byte[] PDF_BYTES = validPdfBytes();

    @TempDir Path tempDir;
    private BusinessRepository businesses;
    private FinancialEngineService engine;
    private FinancialPassportPdfService pdfService;
    private FinancialProfileRepository profiles;
    private FinancialPassportStorage storage;
    private Business business;
    private FinancialSummary summary;
    private ObjectMapper objectMapper;
    private FinancialPassportGenerationService service;

    @BeforeEach
    void setUp() throws IOException {
        businesses = mock(BusinessRepository.class);
        engine = mock(FinancialEngineService.class);
        pdfService = mock(FinancialPassportPdfService.class);
        profiles = mock(FinancialProfileRepository.class);
        storage = mock(FinancialPassportStorage.class);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        business = new Business();
        business.setName("Test Shop");
        summary = sampleSummary();
        when(businesses.findById(BUSINESS_ID)).thenReturn(Optional.of(business));
        when(engine.calculate(BUSINESS_ID, START, END)).thenReturn(summary);
        when(pdfService.generate(eq(business), eq(summary), any(LocalDateTime.class))).thenReturn(PDF_BYTES);
        when(storage.store(BUSINESS_ID, PDF_BYTES)).thenReturn(new FinancialPassportStorage.StoredPdf(
                "27/test-passport.pdf", sha256(PDF_BYTES)));
        when(profiles.saveAndFlush(any(FinancialProfile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        service = new FinancialPassportGenerationService(businesses, engine, pdfService, storage, profiles, objectMapper);
    }

    @Test
    void generatesAndPersistsProfileWithRelativePathHashAndSameSummary() throws Exception {
        FinancialPassportStorage fileStorage = new FileSystemFinancialPassportStorage(tempDir.toString());
        // Use a real filesystem storage instance for this end-to-end unit test.
        service = new FinancialPassportGenerationService(businesses, engine, pdfService, fileStorage, profiles, objectMapper);

        FinancialProfile profile = service.generate(BUSINESS_ID, START, END);

        assertThat(profile.getBusiness()).isSameAs(business);
        assertThat(profile.getPeriodStart()).isEqualTo(START);
        assertThat(profile.getPeriodEnd()).isEqualTo(END);
        assertThat(profile.getEngineVersion()).isEqualTo(FinancialPassportGenerationService.ENGINE_VERSION);
        assertThat(profile.getPdfPath()).doesNotContain(tempDir.toAbsolutePath().toString()).startsWith(BUSINESS_ID + "/");
        assertThat(profile.getPdfSha256()).isEqualTo(sha256(PDF_BYTES)).hasSize(64);
        assertThat(Files.readAllBytes(tempDir.resolve(profile.getPdfPath()))).isEqualTo(PDF_BYTES);
        assertThat(profile.getGeneratedAt()).isNotNull();

        JsonNode metrics = profile.parseMetricsJson();
        assertThat(metrics.path("businessId").asInt()).isEqualTo(BUSINESS_ID);
        assertThat(metrics.path("periodStart").asText()).isEqualTo(START.toString());
        assertThat(metrics.path("totalRevenueMillimes").asLong()).isEqualTo(1_234_500);
        assertThat(metrics.path("revenueByCategoryMillimes").path("SALES").asLong()).isEqualTo(1_234_500);
        assertThat(metrics.path("byProvenance").path("DECLAREE").path("revenueMillimes").asLong()).isEqualTo(1_000_000);
        verify(profiles).saveAndFlush(profile);
        ArgumentCaptor<LocalDateTime> generatedAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(pdfService).generate(eq(business), eq(summary), generatedAt.capture());
        assertThat(profile.getGeneratedAt()).isEqualTo(generatedAt.getValue());
    }

    @Test
    void businessNotFoundStopsBeforeCalculationOrFileGeneration() {
        when(businesses.findById(BUSINESS_ID)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> service.generate(BUSINESS_ID, START, END));

        verifyNoInteractions(engine, pdfService, storage, profiles);
    }

    @Test
    void engineFailureDoesNotGenerateOrStorePdf() {
        when(engine.calculate(BUSINESS_ID, START, END)).thenThrow(new IllegalStateException("engine failed"));

        assertThrows(IllegalStateException.class, () -> service.generate(BUSINESS_ID, START, END));

        verifyNoInteractions(storage, profiles);
        verifyNoInteractions(pdfService);
    }

    @Test
    void pdfGenerationFailureDoesNotStoreOrPersist() {
        when(pdfService.generate(eq(business), eq(summary), any(LocalDateTime.class)))
                .thenThrow(new IllegalStateException("pdf failed"));

        assertThrows(IllegalStateException.class, () -> service.generate(BUSINESS_ID, START, END));

        verifyNoInteractions(storage, profiles);
    }

    @Test
    void invalidPdfBytesAreRejectedBeforeStorageOrPersistence() {
        when(pdfService.generate(eq(business), eq(summary), any(LocalDateTime.class)))
                .thenReturn("not a PDF".getBytes(java.nio.charset.StandardCharsets.US_ASCII));

        assertThrows(IllegalStateException.class, () -> service.generate(BUSINESS_ID, START, END));

        verifyNoInteractions(storage, profiles);
    }

    @Test
    void storageFailureDoesNotPersistProfile() throws IOException {
        when(storage.store(BUSINESS_ID, PDF_BYTES)).thenThrow(new IOException("disk full"));

        assertThrows(IllegalStateException.class, () -> service.generate(BUSINESS_ID, START, END));

        verifyNoInteractions(profiles);
    }

    @Test
    void profilePersistenceFailureDeletesTheAlreadyWrittenPdf() throws Exception {
        FileSystemFinancialPassportStorage fileStorage = new FileSystemFinancialPassportStorage(tempDir.toString());
        service = new FinancialPassportGenerationService(businesses, engine, pdfService, fileStorage, profiles, objectMapper);
        doThrow(new IllegalStateException("database failed")).when(profiles).saveAndFlush(any(FinancialProfile.class));

        assertThrows(IllegalStateException.class, () -> service.generate(BUSINESS_ID, START, END));

        try (var files = Files.walk(tempDir)) {
            assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test
    void transactionRollbackCallbackDeletesPdfAfterProfileSave() throws Exception {
        FileSystemFinancialPassportStorage fileStorage = new FileSystemFinancialPassportStorage(tempDir.toString());
        service = new FinancialPassportGenerationService(businesses, engine, pdfService, fileStorage, profiles, objectMapper);
        TransactionSynchronizationManager.initSynchronization();
        try {
            FinancialProfile profile = service.generate(BUSINESS_ID, START, END);
            Path written = tempDir.resolve(profile.getPdfPath());
            assertThat(Files.exists(written)).isTrue();
            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            assertThat(Files.exists(written)).isFalse();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rejectsInvalidPeriodBeforeLookingUpBusiness() {
        assertThrows(IllegalArgumentException.class, () -> service.generate(BUSINESS_ID, END, START));
        verifyNoInteractions(businesses, engine, pdfService, storage, profiles);
    }

    @Test
    void realStorageUsesRelativePathAndHashesThePersistedBytes() throws Exception {
        FileSystemFinancialPassportStorage fileStorage = new FileSystemFinancialPassportStorage(tempDir.toString());

        FinancialPassportStorage.StoredPdf stored = fileStorage.store(BUSINESS_ID, PDF_BYTES);

        assertThat(Path.of(stored.relativePath()).isAbsolute()).isFalse();
        assertThat(stored.relativePath()).startsWith(BUSINESS_ID + "/").hasSizeLessThanOrEqualTo(255);
        assertThat(stored.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(tempDir.resolve(stored.relativePath())))));
        fileStorage.delete(stored.relativePath());
        assertThat(Files.exists(tempDir.resolve(stored.relativePath()))).isFalse();
    }

    private static FinancialSummary sampleSummary() {
        return new FinancialSummary(BUSINESS_ID, START, END, 1_234_500, 450_000, 784_500,
                3, 2, 1, Map.of("SALES", 1_234_500L), Map.of("RENT", 450_000L), Map.of(
                Transaction.Provenance.DECLAREE, new FinancialSummary.ProvenanceSummary(2, 1_000_000, 450_000),
                Transaction.Provenance.JUSTIFIEE, new FinancialSummary.ProvenanceSummary(1, 234_500, 0)));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private static byte[] validPdfBytes() {
        try (PDDocument document = new PDDocument(); java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
}
