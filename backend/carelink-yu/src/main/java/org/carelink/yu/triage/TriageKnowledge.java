package org.carelink.yu.triage;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import static org.carelink.yu.triage.TriageStore.changed;

@Service
@RequiredArgsConstructor
class TriageKnowledge {
    private final TriageStore store;
    private static final Map<String,String> ALIASES=Map.ofEntries(
            Map.entry("流鼻涕","流涕"), Map.entry("打喷嚏","喷嚏"), Map.entry("发烧","发热"),
            Map.entry("嗓子疼","咽痛"), Map.entry("咽喉痛","咽痛"), Map.entry("咽部疼痛","咽痛"),
            Map.entry("鼻子不通气","鼻塞"), Map.entry("全身无力","乏力"), Map.entry("拉肚子","腹泻"),
            Map.entry("肚子疼","腹痛"), Map.entry("腹部疼痛","腹痛"), Map.entry("肚子胀","腹胀"),
            Map.entry("肚子痛","腹痛"), Map.entry("腹部绞痛","腹痛"), Map.entry("腹部持续性绞痛","腹痛"),
            Map.entry("肠胃持续性绞痛","腹痛"), Map.entry("肚子持续性绞痛","腹痛"),
            Map.entry("头疼","头痛"), Map.entry("想吐","恶心"), Map.entry("胃灼热","烧心"));

    record Direction(String name,List<String> matched,String source,boolean demo) {}
    record Hit(String ref,Direction direction,Map<String,String> departments) {}

    // 初筛只取术语和已审核的风险提示。疾病名称、门诊与医生候选仅用于后续推荐。
    Map<String,Object> screeningHints(String text) {
        var terms=new TreeSet<String>();
        var signs=new LinkedHashSet<String>();
        ALIASES.forEach((word,term)->{if(text.contains(word)) terms.add(term);});
        try {
            store.db.query("""
                    SELECT keywords,review_status,risk_signs FROM disease_knowledge
                    WHERE status='ENABLED' AND review_status IN ('APPROVED','DEMO') ORDER BY id
                    """,r->{
                boolean match=false;
                for (String raw:r.getString("keywords").split(",")) {
                    String term=raw.strip();
                    if (!term.isBlank() && (text.contains(term)||terms.contains(term))) {
                        terms.add(term);
                        match=true;
                    }
                }
                String sign=r.getString("risk_signs");
                if (match && "APPROVED".equals(r.getString("review_status")) && sign!=null && !sign.isBlank())
                    signs.add(sign);
            });
        } catch (org.springframework.dao.DataAccessException ignored) {
            // 检索不可用时仍执行原有模型筛查。
        }
        // 实训参考 https://www.nhs.uk/symptoms/stomach-ache/ 。不是按关键词自动判级。
        if (terms.contains("腹痛") || text.matches("(?s).*(腹|肠胃|肚子|胃).{0,10}(痛|疼).*"))
            signs.addFirst("腹痛需区分起病方式、严重程度、变化和伴随症状。突发剧烈腹痛、呕血、呼吸困难等需紧急处理。切勿为补充信息延误紧急评估。");
        return Map.of("terms",terms.stream().limit(20).toList(),"reference",signs.stream().limit(4).toList());
    }

    List<Hit> retrieve(Long session,Map<Long,String> codes) {
        Set<String> present=new HashSet<>(), excluded=new HashSet<>();
        for (var symptom:store.symptoms(session)) {
            String name=symptom.symptomName().strip();
            (symptom.presenceStatus().equals("PRESENT")?present:excluded).add(ALIASES.getOrDefault(name,name));
        }
        present.removeAll(excluded);
        // 仅索引独立的肯定症状，不在含有否定和推测的自由文本中搜子串。
        if (present.size()<2) return List.of();
        var hits=new LinkedHashMap<Long,Hit>();
        store.db.query("""
                SELECT k.id,k.disease_name,k.keywords,k.source,k.review_status,d.department_id,d.recommendation_reason
                FROM disease_knowledge k JOIN disease_department d ON d.disease_id=k.id
                WHERE k.status='ENABLED' AND k.review_status IN ('APPROVED','DEMO')
                ORDER BY k.id,d.priority,d.department_id
                """, r->{
            String dept=codes.get(r.getLong("department_id"));
            if (dept==null) return;
            var matches=Arrays.stream(r.getString("keywords").split(",")).map(String::strip)
                    .distinct().filter(present::contains).toList();
            if (matches.size()<2) return;
            long id=r.getLong("id");
            var direction=new Direction(r.getString("disease_name"),matches,r.getString("source"),
                    "DEMO".equals(r.getString("review_status")));
            hits.computeIfAbsent(id,key->new Hit("R"+key,direction,new LinkedHashMap<>()))
                    .departments().put(dept,r.getString("recommendation_reason"));
        });
        return hits.values().stream().sorted(Comparator.comparingInt((Hit h)->h.direction().matched().size()).reversed())
                .limit(6).toList();
    }

    static List<Direction> select(List<Hit> hits,JsonNode refs,Set<String> departments) {
        if (!refs.isArray() || refs.size()>3) throw changed();
        var selected=new LinkedHashSet<Direction>();
        for (var ref:refs) {
            var hit=hits.stream().filter(h->h.ref().equals(ref.asText())).findFirst().orElseThrow(TriageStore::changed);
            if (Collections.disjoint(hit.departments().keySet(),departments) || !selected.add(hit.direction())) throw changed();
        }
        return List.copyOf(selected);
    }
}
