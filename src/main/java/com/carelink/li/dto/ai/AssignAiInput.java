package com.carelink.li.dto.ai;

import java.util.List;

/**
 * ASSIGN 场景 input。candidates 为非空对象数组。
 */
public record AssignAiInput(List<Candidate> candidates) {

    public record Candidate(String equipmentRef, String projectType, Integer load) {
    }
}
