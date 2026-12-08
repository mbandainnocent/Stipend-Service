package com.stipend.service.Controller;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.stipend.service.DTO.StipendRecalculationResultDTO;
import com.stipend.service.DTO.StipendRunReportDTO;
import com.stipend.service.Repository.StipendRunIssueRepository;
import com.stipend.service.StipendRecords.StipendRecalculationService;
import com.stipend.service.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = StipendRunReportController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "app.jwt.secret=" + StipendRunReportControllerTest.SECRET,
        "app.security.finance-roles=ADMIN,FINANCE"
})
class StipendRunReportControllerTest {

    // Same default as the attendance service: 58 bytes.
    static final String SECRET = "change-this-to-a-long-secure-secret-key-at-least-32-bytes";
    private static final String CALCULATE = "/api/v1/stipend-runs/2026/11/calculate";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private StipendRunIssueRepository issueRepository;

    @MockBean
    private StipendRecalculationService recalculationService;

    @Test
    void adminAndFinanceCanCalculateAClosedMonth() throws Exception {
        when(recalculationService.recalculate(2026, 11, "admin@igire.test"))
                .thenReturn(new StipendRecalculationResultDTO(2026, 11, "admin@igire.test", Instant.now(), 3, 1,
                        new StipendRunReportDTO(2026, 11, List.of(), List.of(), List.of())));

        for (String role : List.of("ROLE_ADMIN", "ROLE_FINANCE")) {
            mockMvc.perform(post(CALCULATE).header("Authorization", bearer(role)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.stipendsCalculated").value(3))
                    .andExpect(jsonPath("$.stipendsUnchanged").value(1))
                    .andExpect(jsonPath("$.triggeredBy").value("admin@igire.test"));
        }
    }

    @Test
    void trainersAndStudentsCannotCalculate() throws Exception {
        for (String role : List.of("ROLE_TRAINER", "ROLE_STUDENT")) {
            mockMvc.perform(post(CALCULATE).header("Authorization", bearer(role)))
                    .andExpect(status().isForbidden());
        }
        verify(recalculationService, never()).recalculate(anyInt(), anyInt(), anyString());
    }

    @Test
    void calculatingWithoutATokenIsUnauthorized() throws Exception {
        mockMvc.perform(post(CALCULATE)).andExpect(status().isUnauthorized());
    }

    @Test
    void anUnfinishedMonthIsABadRequest() throws Exception {
        when(recalculationService.recalculate(2026, 12, "admin@igire.test"))
                .thenThrow(new IllegalArgumentException("2026-12 is not over yet"));

        mockMvc.perform(post("/api/v1/stipend-runs/2026/12/calculate").header("Authorization", bearer("ROLE_ADMIN")))
                .andExpect(status().isBadRequest());
    }

    private static String bearer(String role) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("admin@igire.test")
                .claim("roles", List.of(role))
                .issueTime(new Date())
                .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                .build();
        byte[] key = SECRET.getBytes(StandardCharsets.UTF_8);
        // The 58-byte secret makes jjwt (and SecurityConfig) use HS384.
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS384), claims);
        jwt.sign(new MACSigner(key));
        return "Bearer " + jwt.serialize();
    }
}
