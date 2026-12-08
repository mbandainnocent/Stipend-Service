package com.stipend.service;

import com.stipend.service.Repository.MonthlyStipendRepository;
import com.stipend.service.StipendRecords.MonthlyStipendService;
import com.stipend.service.StipendRecords.StipendRecalculationService;
import com.stipend.service.service.FinanceStipendReadService;
import com.stipend.service.service.FinanceStipendWorkflowService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Builds the beans that have more than one constructor through Spring itself, as the app
 * does at startup. Unit tests call the constructors directly, so they cannot catch a
 * missing {@code @Autowired} (which crashes startup with "No default constructor found").
 */
class BeanConstructionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(MonthlyStipendService.class, () -> mock(MonthlyStipendService.class))
            .withBean(MonthlyStipendRepository.class, () -> mock(MonthlyStipendRepository.class))
            .withBean(FinanceStipendReadService.class, () -> mock(FinanceStipendReadService.class))
            .withBean(StipendRecalculationService.class)
            .withBean(FinanceStipendWorkflowService.class);

    @Test
    void multiConstructorBeansAreCreatedBySpring() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(StipendRecalculationService.class);
            assertThat(context).hasSingleBean(FinanceStipendWorkflowService.class);
        });
    }
}
