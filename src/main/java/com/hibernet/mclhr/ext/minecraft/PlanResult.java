package com.hibernet.mclhr.ext.minecraft;

import java.util.List;

/** 规划结果：启动计划 + 非致命告警（未解析占位符、缺失的可选库等）。 */
public record PlanResult(LaunchPlan plan, List<String> warnings) {
    public PlanResult {
        warnings = List.copyOf(warnings);
    }
}
