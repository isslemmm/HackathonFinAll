package tn.mizan.backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tn.mizan.backend.controller.FinancialPassportController;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.FinancialProfile;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.FinancialProfileRepository;
import tn.mizan.backend.service.FileSystemFinancialPassportStorage;
import tn.mizan.backend.service.FinancialPassportGenerationService;
import tn.mizan.backend.service.FinancialPassportStorage;

import java.io.IOException;
import java.security.Principal;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FinancialPassportControllerTest {
    private static final Integer USER_ID = 12;
    private static final Integer BUSINESS_ID = 31;
    private static final byte[] PDF = "%PDF fake".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    @TempDir Path tempDir;
    private BusinessRepository businesses;
    private FinancialProfileRepository profiles;
    private FinancialPassportGenerationService generation;
    private FinancialPassportStorage storage;
    private Business business;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws IOException {
        businesses = mock(BusinessRepository.class);
        profiles = mock(FinancialProfileRepository.class);
        generation = mock(FinancialPassportGenerationService.class);
        storage = mock(FinancialPassportStorage.class);
        business = mock(Business.class);
        when(business.getId()).thenReturn(BUSINESS_ID);
        when(businesses.findByUserId(USER_ID)).thenReturn(Optional.of(business));
        when(storage.read("31/report.pdf")).thenReturn(PDF);

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new FinancialPassportController(businesses, profiles, generation, storage))
                .setMessageConverters(new ByteArrayHttpMessageConverter(), new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void generatesPassportAndReturnsCreatedDto() throws Exception {
        FinancialProfile profile = profile(44, "31/report.pdf");
        when(generation.generate(eq(BUSINESS_ID), eq(LocalDate.of(2026, 1, 1)), eq(LocalDate.of(2026, 1, 31))))
                .thenReturn(profile);

        mvc.perform(post("/api/financial-passports")
                        .principal(userPrincipal())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"periodStart":"2026-01-01","periodEnd":"2026-01-31"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(44))
                .andExpect(jsonPath("$.metrics.totalRevenueMillimes").value(1234000))
                .andExpect(jsonPath("$.downloadUrl").value("/api/financial-passports/44/pdf"))
                .andExpect(jsonPath("$.pdfPath").doesNotExist());
        verify(businesses).findByUserId(USER_ID);
        verify(generation).generate(BUSINESS_ID, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));
    }

    @Test
    void unauthenticatedRequestGetsUnauthorized() throws Exception {
        mvc.perform(get("/api/financial-passports"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userWithoutBusinessGetsUnauthorized() throws Exception {
        when(businesses.findByUserId(USER_ID)).thenReturn(Optional.empty());

        mvc.perform(get("/api/financial-passports").principal(userPrincipal()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(profiles);
    }

    @Test
    void reversedDatesAreRejectedAndGenerationIsNotCalled() throws Exception {
        mvc.perform(post("/api/financial-passports")
                        .principal(userPrincipal())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"periodStart":"2026-02-01","periodEnd":"2026-01-01"}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(generation);
    }

    @Test
    void generationFailureReturnsGenericInternalError() throws Exception {
        when(generation.generate(eq(BUSINESS_ID), any(LocalDate.class), any(LocalDate.class)))
                .thenThrow(new IllegalStateException("sensitive internal detail"));

        mvc.perform(post("/api/financial-passports")
                        .principal(userPrincipal())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"periodStart":"2026-01-01","periodEnd":"2026-01-31"}
                                """))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sensitive"))));
    }

    @Test
    void unavailableChromiumReturnsActionableServiceUnavailable() throws Exception {
        when(generation.generate(eq(BUSINESS_ID), any(LocalDate.class), any(LocalDate.class)))
                .thenThrow(new tn.mizan.backend.service.FinancialPassportPdfService.RendererUnavailableException(
                        new IllegalStateException("private executable path")));
        mvc.perform(post("/api/financial-passports").principal(userPrincipal())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-01-31\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("install chromium --only-shell")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private executable"))));
    }

    @Test
    void historyUsesOnlyTheResolvedBusinessAndReturnsSnapshotWithoutFilePath() throws Exception {
        FinancialProfile historicalProfile = profile(44, "private/path.pdf");
        when(profiles.findByBusinessIdOrderByGeneratedAtDesc(BUSINESS_ID)).thenReturn(List.of(historicalProfile));

        mvc.perform(get("/api/financial-passports").principal(userPrincipal()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(44))
                .andExpect(jsonPath("$[0].metrics.totalRevenueMillimes").value(1234000))
                .andExpect(jsonPath("$[0].downloadUrl").value("/api/financial-passports/44/pdf"))
                .andExpect(jsonPath("$[0].pdfPath").doesNotExist());
        verify(profiles).findByBusinessIdOrderByGeneratedAtDesc(BUSINESS_ID);
    }

    @Test
    void downloadsOwnedPdfWithAttachmentHeaders() throws Exception {
        FinancialProfile ownedProfile = profile(44, "31/report.pdf");
        when(profiles.findByIdAndBusiness_Id(44, BUSINESS_ID)).thenReturn(Optional.of(ownedProfile));

        mvc.perform(get("/api/financial-passports/44/pdf").principal(userPrincipal()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("MIZAN-Financial-Passport-44.pdf")))
                .andExpect(content().bytes(PDF));
        verify(profiles).findByIdAndBusiness_Id(44, BUSINESS_ID);
    }

    @Test
    void foreignOrMissingProfileReturnsSameNotFoundResponse() throws Exception {
        when(profiles.findByIdAndBusiness_Id(44, BUSINESS_ID)).thenReturn(Optional.empty());

        mvc.perform(get("/api/financial-passports/44/pdf").principal(userPrincipal()))
                .andExpect(status().isNotFound());
        verifyNoInteractions(storage);
    }

    @Test
    void missingPhysicalPdfReturnsNotFound() throws Exception {
        FinancialProfile profile = profile(44, "31/missing.pdf");
        when(profiles.findByIdAndBusiness_Id(44, BUSINESS_ID)).thenReturn(Optional.of(profile));
        when(storage.read("31/missing.pdf")).thenThrow(new java.nio.file.NoSuchFileException("internal path"));

        mvc.perform(get("/api/financial-passports/44/pdf").principal(userPrincipal()))
                .andExpect(status().isNotFound());
    }

    @Test
    void filesystemStorageRejectsTraversalAndReadsFilesUnderRoot() throws Exception {
        FileSystemFinancialPassportStorage fileStorage = new FileSystemFinancialPassportStorage(tempDir.toString());
        assertThrows(IOException.class, () -> fileStorage.read("../outside.pdf"));
        assertThrows(IOException.class, () -> fileStorage.read("31/../../outside.pdf"));
        assertThrows(IOException.class, () -> fileStorage.read(tempDir.resolve("outside.pdf").toString()));

        Files.createDirectories(tempDir.resolve("31"));
        Files.write(tempDir.resolve("31/test.pdf"), PDF);
        assertThat(fileStorage.read("31/test.pdf")).isEqualTo(PDF);
    }

    private static Principal userPrincipal() { return () -> USER_ID.toString(); }

    private FinancialProfile profile(Integer id, String path) {
        FinancialProfile profile = mock(FinancialProfile.class);
        when(profile.getId()).thenReturn(id);
        when(profile.getPeriodStart()).thenReturn(LocalDate.of(2026, 1, 1));
        when(profile.getPeriodEnd()).thenReturn(LocalDate.of(2026, 1, 31));
        when(profile.getGeneratedAt()).thenReturn(LocalDateTime.of(2026, 2, 1, 10, 15));
        when(profile.getEngineVersion()).thenReturn("1.0.0");
        when(profile.getPdfSha256()).thenReturn("a".repeat(64));
        when(profile.getPdfPath()).thenReturn(path);
        when(profile.parseMetricsMap()).thenReturn(java.util.Map.of("totalRevenueMillimes", 1_234_000L));
        return profile;
    }
}
