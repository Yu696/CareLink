package org.carelink.yu.schedule;

import org.carelink.yu.schedule.dto.LevelView;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.mapper.RegistrationLevelMapper;
import org.carelink.yu.schedule.service.LevelService;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 第一批联调集成测试：BASE-08（LevelService.listEnabled）与 LEVEL-01（GET /api/v1/registration-levels）。
 */
class RegistrationLevelBatch1Test extends AbstractDbIntegrationTest {

    @Autowired
    private LevelService levelService;

    @Autowired
    private RegistrationLevelMapper registrationLevelMapper;

    @Test
    void base08ListEnabledReturnsActiveLevelsInSortOrder() {
        insertDisabledLevel("TEST_OFF", "停用测试号", new BigDecimal("25.00"), 5);

        List<LevelView> enabled = levelService.listEnabled();
        assertThat(enabled).hasSize(3);
        assertThat(enabled).extracting(LevelView::levelCode).containsExactly("NORMAL", "EXPERT", "SPECIAL");
        assertThat(enabled.get(0).registrationLevelId()).isEqualTo(301L);
        assertThat(enabled.get(0).registrationFee()).isEqualByComparingTo("10.00");
        assertThat(enabled.get(0).status()).isEqualTo(EnableStatus.ENABLED);
    }

    @Test
    void level01EnforcesAuthAndPatientVisibility() throws Exception {
        insertDisabledLevel("TEST_OFF_WEB", "停用号别", new BigDecimal("20.00"), 40);

        // 未登录 -> 401
        mockMvc.perform(get("/api/v1/registration-levels"))
                .andExpect(status().isUnauthorized());

        // 患者仅见启用项，ID 序列化为字符串
        mockMvc.perform(get("/api/v1/registration-levels").with(asRole(1002L, "PATIENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].registrationLevelId").value("301"))
                .andExpect(jsonPath("$.data[0].levelCode").value("NORMAL"))
                .andExpect(jsonPath("$.data[0].registrationFee").value(10.00));

        // 患者查询 DISABLED 返回空列表
        mockMvc.perform(get("/api/v1/registration-levels").param("status", "DISABLED").with(asRole(1002L, "PATIENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        // 管理员可看全部并按 DISABLED 筛选
        mockMvc.perform(get("/api/v1/registration-levels").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4));

        mockMvc.perform(get("/api/v1/registration-levels").param("status", "DISABLED").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].levelCode").value("TEST_OFF_WEB"));

        // 非法状态值 -> 400 / 45001
        mockMvc.perform(get("/api/v1/registration-levels").param("status", "INVALID").with(asAdmin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(45001));
    }

    private void insertDisabledLevel(String code, String name, BigDecimal fee, int sortOrder) {
        RegistrationLevel level = new RegistrationLevel();
        level.setLevelCode(code);
        level.setRegistrationLevelName(name);
        level.setRegistrationFee(fee);
        level.setSortOrder(sortOrder);
        level.setStatus(EnableStatus.DISABLED);
        level.setDeleted(false);
        registrationLevelMapper.insert(level);
    }
}
