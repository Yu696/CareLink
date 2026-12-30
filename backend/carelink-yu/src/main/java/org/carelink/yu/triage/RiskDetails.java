package org.carelink.yu.triage;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.stream.Collectors;

/** 只展示受控的分流说明和患者原话，禁止拼入模型生成的诊断或自由文本。 */
record RiskDetails(String riskReason,List<String> riskEvidence,List<String> missingInformation,
                   String recommendedDepartment,boolean allowRoutineRegistration) {
    private static final Map<String,String> FIELDS=Map.of(
            "ONSET","起病方式","DURATION","持续时间","LOCATION","不适部位","SEVERITY","严重程度",
            "PROGRESSION","症状变化","ASSOCIATED","伴随症状");
    private static final Map<String,String> REASONS=Map.of(
            "ONSET","起病方式","SEVERITY","症状程度","WORSENING","症状变化",
            "ASSOCIATED","同时出现的不适","PERSISTENCE","持续时间");

    record Evidence(String ref,String text) {}

    static List<Evidence> references(List<String> patientStatements) {
        var rows=new ArrayList<Evidence>();
        for (String statement:patientStatements) {
            // 保留完整句子及否定词，不能把「没有胸痛」截取成「胸痛」。
            for (String raw:statement.split("[。！？\\n]+")) {
                String text=raw.strip();
                if (!text.isBlank() && text.length()<=160 && rows.size()<16)
                    rows.add(new Evidence("E"+(rows.size()+1),text));
            }
        }
        return rows;
    }

    static RiskDetails explain(String level,String step,JsonNode output,List<Evidence> evidence) {
        boolean urgent="URGENT".equals(level) || "EMERGENCY".equals(level);
        boolean routine="ROUTINE".equals(level);
        boolean failed="SERVICE_UNAVAILABLE".equals(step);
        var quotes=new LinkedHashSet<String>();
        var missing=new LinkedHashSet<String>();
        String focus=null;
        if (output!=null && !failed) {
            var byRef=evidence.stream().collect(Collectors.toMap(Evidence::ref,Evidence::text));
            if (output.path("evidenceRefs").isArray()) for (var ref:output.path("evidenceRefs")) {
                String quote=byRef.get(ref.asText());
                if (quote!=null && quotes.size()<3) quotes.add(quote);
            }
            if (output.path("missingInformation").isArray()) for (var field:output.path("missingInformation")) {
                String label=FIELDS.get(field.asText());
                if (label!=null) missing.add(label);
            }
            if (!quotes.isEmpty()) focus=REASONS.get(output.path("riskReasonCode").asText());
        }
        String reason=switch(level) {
            case "EMERGENCY" -> "在线筛查提示可能存在需要立即急救的情况，不能等待普通门诊。";
            case "URGENT" -> "在线信息不足以排除需要尽快处理的问题，需要现场评估。";
            case "ROUTINE" -> step==null?"可继续核对症状。":"还需补充分科信息。";
            default -> failed?"服务未完成风险筛查。":"现有信息不足以判断能否安全继续，请联系人工分诊。";
        };
        if (focus!=null && urgent) reason="本次筛查重点关注"+focus+"。"+reason;
        return new RiskDetails(reason,List.copyOf(quotes),List.copyOf(missing),
                urgent?"急诊科":null,routine && step==null);
    }
}
