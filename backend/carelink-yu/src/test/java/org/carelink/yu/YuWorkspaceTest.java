package org.carelink.yu;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.carelink.yu.registration.support.TriageGateway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class YuWorkspaceTest {
    static final ObjectMapper JSON=new ObjectMapper();
    static final String SHEN=UUID.randomUUID().toString(), LI=UUID.randomUUID().toString();
    static final String PASS=UUID.randomUUID().toString(), T="/api/v1/triage";
    static HttpServer server;
    @TempDir static Path root;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired TriageGateway gateway;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry p) throws IOException {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/chat/completions",e->{
            try(e) {
                var req=JSON.readTree(e.getRequestBody());
                String prompt=req.at("/messages/0/content").asText();
                String input=req.at("/messages/1/content").asText();
                if (!"Bearer test".equals(e.getRequestHeaders().getFirst("Authorization")) ||
                    !req.path("model").asText().equals("deepseek-flash") || !req.at("/thinking/type").asText().equals("enabled"))
                    { e.sendResponseHeaders(400,-1); return; }
                String body;
                if (req.path("stream").asBoolean()) {
                    e.getResponseHeaders().set("Content-Type","text/event-stream");
                    body="""
                        data: {"choices":[{"delta":{"reasoning_content":"hidden"}}]}

                        data: {"choices":[{"delta":{"content":"请补充持续时间"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                        """;
                } else {
                    e.getResponseHeaders().set("Content-Type","application/json");
                    String content;
                    if (input.contains("offline")) { e.sendResponseHeaders(503,-1); return; }
                    if (input.contains("bad-json")) content="{";
                    else if (prompt.contains("missingFields") && prompt.contains("results"))
                        content="{\"diagnosisAdvice\":\"待核对\",\"evidence\":\"演示项\",\"missingFields\":[]}";
                    else if (prompt.contains("aiSuggestion")) {
                        String suggestion=input.contains("bad-enum")?"OK":input.contains("force-pass")?"PASS":"UNCHECKED";
                        content=JSON.writeValueAsString(Map.of("aiSuggestion",suggestion,"warnings",List.of(),
                            "aiRemark","字".repeat(input.contains("long-note")?1001:1000)));
                    } else if (prompt.contains("deptId")) {
                        content="""
                            {"directionIds":[],"departments":[{"deptId":"K1","rank":1,"reason":"演示"}],
                             "doctors":[{"deptId":"K1","doctorId":"D1","rank":1,"reason":"演示"}]}
                            """;
                        if (input.contains("invalid-dept")) content=content.replace("K1","K99");
                        if (input.contains("R8101")) content=content.replace("[]","[\"R8101\"]");
                        if (input.contains("bad-ref")) content=content.replace("[]","[\"R9999\"]");
                    } else if (prompt.contains("equipmentRef")) content="{\"equipmentRef\":\"E1\",\"reason\":\"空闲\"}";
                    else if (input.contains("evidence-test") && input.contains("突发剧烈腹痛")) content="""
                        {"riskLevel":"URGENT","riskReasonCode":"PERSISTENCE","evidenceRefs":["E1","虚构症状","E99","E1"],
                         "missingInformation":["SEVERITY","DURATION","INVALID"],"followUp":"DURATION"}
                        """;
                    else if (input.contains("emergency-minimal")) content="{\"riskLevel\":\"EMERGENCY\"}";
                    else content="""
                        {"riskLevel":"%s","followUp":"%s","symptoms":[{"symptomName":"测试不适","presenceStatus":"PRESENT"}]}
                        """.formatted(input.contains("urgent-test")?"EMERGENCY":input.contains("unclear-test")?"UNKNOWN":"ROUTINE",
                                JSON.readTree(input).path("text").asText().endsWith("-ask")?"DURATION":"NONE");
                    body=JSON.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason","stop",
                            "message",Map.of("content",content)))));
                }
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                e.sendResponseHeaders(200,bytes.length);
                e.getResponseBody().write(bytes);
            }
        });
        server.start();
        p.add("carelink.ai.base-url",()->"http://127.0.0.1:"+server.getAddress().getPort());
        p.add("DEEPSEEK_API_KEY",()->"test");
        p.add("DEEPSEEK_MODEL",()->"deepseek-flash");
        p.add("carelink.services.shen",()->SHEN);
        p.add("carelink.services.li",()->LI);
        p.add("carelink.sso.shen",()->"https://shen.test/auth/callback");
        p.add("carelink.sso.exam",()->"https://li.test/exam/login.html");
        p.add("carelink.sso.pharmacy",()->"https://li.test:8443/pharmacy/login.html");
        p.add("carelink.demo-password",()->PASS);
        p.add("carelink.files-root",()->root.toString());
        p.add("spring.datasource.url",()->"jdbc:h2:mem:yu_workspace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    }
    @AfterAll static void stop() { if(server!=null) server.stop(0); }

    JsonNode data(MockHttpServletRequestBuilder q) throws Exception {
        var r=mvc.perform(q).andExpect(status().is2xxSuccessful()).andReturn();
        return JSON.readTree(r.getResponse().getContentAsByteArray()).get("data");
    }
    String login(String user) throws Exception {
        return "Bearer "+data(post("/api/v1/auth/login").contentType("application/json")
                .content(JSON.writeValueAsBytes(Map.of("username",user,"password",PASS)))).get("token").asText();
    }
    MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder q,String token,Object body) throws Exception {
        return q.header("Authorization",token).contentType("application/json").content(JSON.writeValueAsBytes(body));
    }

    private MockHttpServletRequestBuilder exchange(String service, String code) throws Exception {
        return post("/internal/v1/auth/exchange").header("X-Service-Token",service)
                .contentType("application/json").content(JSON.writeValueAsBytes(Map.of("code",code)));
    }

    @Test void ssoWorkspaces() throws Exception {
        String doctor=login("demo_doctor"), patient=login("demo_patient");
        String issue="/api/v1/auth/sso/code", targets="/api/v1/auth/sso/targets";
        String me="/internal/v1/auth/me";
        var selection=Map.of("target","outpatient");
        mvc.perform(get(targets)).andExpect(status().isUnauthorized());
        assertThat(data(get(targets).header("Authorization",patient)).size()).isZero();
        mvc.perform(json(post(issue),patient,selection)).andExpect(status().isForbidden());
        mvc.perform(json(post(issue),doctor,Map.of("target","pharmacy"))).andExpect(status().isForbidden());
        assertThat(data(get(targets).header("Authorization",doctor)).toString())
                .isEqualTo("[\"outpatient\",\"inpatient\",\"exam\"]");
        var ticket=data(json(post(issue),doctor,selection));
        assertThat(ticket.path("callback").asText()).isEqualTo("https://shen.test/auth/callback");
        assertThat(ticket.path("expiresIn").asInt()).isEqualTo(60);
        String code=ticket.get("code").asText();
        mvc.perform(exchange("invalid",code)).andExpect(status().isForbidden());
        mvc.perform(exchange(LI,code)).andExpect(status().isUnauthorized());
        var result=data(exchange(SHEN,code));
        mvc.perform(exchange(SHEN,code)).andExpect(status().isUnauthorized());
        String token=result.path("token").asText();
        assertThat(result.at("/user/userId").asText()).isEqualTo("1003");
        assertThat(data(get(me).header("X-Service-Token",SHEN).header("X-Workspace-Token",token))
                .path("target").asText()).isEqualTo("outpatient");
        mvc.perform(get(me).header("X-Service-Token",LI).header("X-Workspace-Token",token))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
        var exam=data(json(post(issue),doctor,Map.of("target","exam")));
        assertThat(data(exchange(LI,exam.get("code").asText())).at("/user/target").asText()).isEqualTo("exam");
        String unused=data(json(post(issue),doctor,selection)).get("code").asText();
        mvc.perform(post("/internal/v1/auth/logout").header("X-Service-Token",SHEN)
                .header("X-Workspace-Token",token)).andExpect(status().isOk());
        mvc.perform(exchange(SHEN,unused)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization",doctor)).andExpect(status().isUnauthorized());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void ssoChecksStaffAtExchange() throws Exception {
        String pharmacy=login("demo_pharmacy"), doctor=login("demo_doctor");
        String issue="/api/v1/auth/sso/code", targets="/api/v1/auth/sso/targets";
        db.update("INSERT INTO doctor(id,user_id,employee_no,gender,title,status) VALUES(3906,1006,'SSO06','FEMALE','药师','ACTIVE')");
        db.update("INSERT INTO doctor_department(id,doctor_id,department_id,is_primary,outpatient_enabled,status) VALUES(3907,3906,201,1,0,'ENABLED')");
        assertThat(data(get(targets).header("Authorization",pharmacy)).toString()).isEqualTo("[\"pharmacy\"]");
        var ticket=data(json(post(issue),pharmacy,Map.of("target","pharmacy")));
        assertThat(ticket.get("callback").asText()).isEqualTo("https://li.test:8443/pharmacy/login.html");
        db.update("UPDATE doctor SET status='INACTIVE' WHERE id=3906");
        mvc.perform(exchange(LI,ticket.get("code").asText())).andExpect(status().isForbidden());
        db.update("UPDATE doctor_department SET outpatient_enabled=0 WHERE doctor_id=3001");
        mvc.perform(json(post(issue),doctor,Map.of("target","outpatient"))).andExpect(status().isForbidden());
        String nurse=login("demo_nurse");
        db.update("INSERT INTO nurse(id,user_id,employee_no,department_id,nurse_type,gender) VALUES(3997,1007,'SSO07',201,'BOTH','FEMALE')");
        assertThat(data(get(targets).header("Authorization",nurse)).toString()).isEqualTo("[\"inpatient\"]");
    }

    @Test void accounts() throws Exception {
        String admin=login("demo_admin"), patient=login("demo_patient");
        String users="/api/v1/users";
        mvc.perform(get(users).header("Authorization",patient)).andExpect(status().isForbidden());
        var user=data(json(post(users),admin,Map.of("username","new_staff","password",PASS,"realName","测试","roleIds",List.of(103))));
        String path=users+"/"+user.get("userId").asText();
        assertThat(data(get(users).param("roleCode","DOCTOR").param("keyword","new_staff")
                .header("Authorization",admin)).get("total").asInt()).isOne();
        String staff=login("new_staff");
        data(json(put(path+"/password"),admin,Map.of("newPassword",UUID.randomUUID().toString())));
        mvc.perform(get("/api/v1/auth/me").header("Authorization",staff)).andExpect(status().isUnauthorized());
        data(json(patch(path+"/status"),admin,Map.of("status","DISABLED")));
        try {
            data(json(put(users+"/1003/roles"),admin,Map.of("roleIds",List.of(104))));
            assertThat(db.queryForObject("select outpatient_enabled from doctor_department where id=3101",Integer.class)).isZero();
        } finally {
            data(json(put(users+"/1003/roles"),admin,Map.of("roleIds",List.of(103,104,108))));
            db.update("update doctor_department set outpatient_enabled=1 where id=3101");
        }
    }
    @Test void liReportUploadAndMetadataOnly() throws Exception {
        String url="/internal/v1/files";
        var part=new MockMultipartFile("file","report","application/octet-stream","模拟报告".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String key="a".repeat(64);
        var file=data(multipart(url).file(part).param("bizType","REPORT").param("bizId","501")
                .header("X-Service-Token",LI).header("Idempotency-Key",key));
        assertThat(file.get("fileId").isTextual()).isTrue();
        assertThat(file.get("bizId").textValue()).isEqualTo("501");
        assertThat(file.get("bizType").asText()).isEqualTo("REPORT");
        assertThat(file.get("contentType").asText()).isEqualTo("text/plain");
        assertThat(file.has("storagePath")).isFalse();
        var again=data(multipart(url).file(part).param("bizType","REPORT").param("bizId","501")
                .header("X-Service-Token",LI).header("Idempotency-Key",key));
        assertThat(again.get("fileId")).isEqualTo(file.get("fileId"));
        String path=url+"/"+file.get("fileId").asText();
        mvc.perform(get(path).param("bizType","REPORT").param("bizId","501").header("X-Service-Token",LI))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.bizId").value("501"));
        mvc.perform(get(path).param("bizType","REPORT").param("bizId","502").header("X-Service-Token",LI))
                .andExpect(status().isForbidden());
        mvc.perform(get(path+"/download").param("bizType","REPORT").param("bizId","501").header("X-Service-Token",LI))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).param("bizType","REPORT").param("bizId","501").header("X-Service-Token",SHEN))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(url).file(part).param("bizType","EMR_ARCHIVE").param("bizId","501")
                .header("X-Service-Token",LI).header("Idempotency-Key",key)).andExpect(status().isForbidden());
        mvc.perform(multipart(url).file(part).param("bizType","REPORT").param("bizId","501")
                .header("X-Service-Token",SHEN).header("X-Actor-User-Id","1003").header("Idempotency-Key",key))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(url).file("file",new byte[]{0,1}).param("bizType","REPORT").param("bizId","501")
                .header("X-Service-Token",LI).header("Idempotency-Key","invalid-report")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/files/"+file.get("fileId").asText()).header("Authorization",login("demo_admin")))
                .andExpect(status().isForbidden());
    }

    @Test void archiveIsolation() throws Exception {
        String url="/internal/v1/files";
        var part=new MockMultipartFile("file","档案.json","application/json","{}".getBytes());
        var file=data(multipart(url).file(part).param("bizType","EMR_ARCHIVE").param("bizId","1")
                .header("X-Service-Token",SHEN).header("X-Actor-User-Id","1003").header("Idempotency-Key","archive"));
        assertThat(file.has("storagePath")).isFalse();
        String path=url+"/"+file.get("fileId").asText();
        mvc.perform(get(path).param("bizType","EMR_ARCHIVE").param("bizId","2").header("X-Service-Token",SHEN))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).param("bizType","EMR_ARCHIVE").param("bizId","1").header("X-Service-Token",LI))
                .andExpect(status().isForbidden());
        mvc.perform(get(path+"/download").param("bizType","EMR_ARCHIVE").param("bizId","1").header("X-Service-Token",SHEN))
                .andExpect(status().isOk()).andExpect(content().bytes("{}".getBytes()));
        mvc.perform(get("/api/v1/files/"+file.get("fileId").asText()).header("Authorization",login("demo_admin")))
                .andExpect(status().isForbidden());
    }
    private ResultActions basic(String service, String actor, String params) throws Exception {
        return mvc.perform(get("/internal/v1/patients/2001/basic?purpose="+params)
                .header("X-Service-Token",service).header("X-Actor-User-Id",actor));
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void inpatientAccessRequiresShenActiveStaffAndBasis() throws Exception {
        String record="INPATIENT_RECORD&encounterId=45";
        String application="INPATIENT_APPLICATION";
        for (var path:List.of(record,application+"&applicationId=91",application+"&intakeRef=INT-91"))
            basic(SHEN,"1003",path).andExpect(status().isOk()).andExpect(jsonPath("$.data.patientId").value("2001"));
        for (var path:List.of("INPATIENT_RECORD",record.replace("45","0"),application,
                application+"&applicationId=-1",record+"&registrationId=999999999","NURSING&encounterId=45"))
            basic(SHEN,"1003",path).andExpect(status().isForbidden());
        for (var actor:List.of("1002","1005","9999999"))
            basic(SHEN,actor,record).andExpect(status().isForbidden());
        basic(LI,"1003",record).andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/patients/2001/basic?purpose="+record).header("X-Service-Token",SHEN))
                .andExpect(status().isForbidden());
        db.update("insert into nurse(id,user_id,employee_no,department_id,nurse_type,gender) values(3999,1007,'TEST-N',201,'BOTH','UNKNOWN')");
        basic(SHEN,"1007","NURSING&encounterId=45").andExpect(status().isOk());
        db.update("update nurse set nurse_type='OUTPATIENT' where id=3999");
        basic(SHEN,"1007","NURSING&encounterId=45").andExpect(status().isForbidden());
        db.update("update sys_user set status='DISABLED' where id=1003");
        basic(SHEN,"1003",record).andExpect(status().isForbidden());
    }

    @Test void inpatientPrecheckAndBatchSharePolicy() throws Exception {
        for(var key:List.of(SHEN,LI)) {
            var result=data(post("/internal/v1/patients/verify-access").header("X-Service-Token",key)
                    .header("X-Actor-User-Id","1003").contentType("application/json")
                    .content(JSON.writeValueAsBytes(Map.of("patientId",2001,"encounterId",45,"purpose","INPATIENT_RECORD"))));
            assertThat(result.path("allowed").asBoolean()).isEqualTo(key.equals(SHEN));
        }
        String url="/internal/v1/patients/batch";
        var item=Map.of("patientId",2001,"encounterId",45);
        mvc.perform(post(url).header("X-Service-Token",SHEN).header("X-Actor-User-Id","1003")
                .contentType("application/json").content(JSON.writeValueAsBytes(Map.of(
                        "purpose","INPATIENT_RECORD","items",List.of(item)))))
                .andExpect(status().isOk());
        mvc.perform(post(url).header("X-Service-Token",SHEN).header("X-Actor-User-Id","1003")
                .contentType("application/json").content(JSON.writeValueAsBytes(Map.of(
                        "purpose","INPATIENT_RECORD","items",List.of(item,Map.of("patientId",2002))))))
                .andExpect(status().isForbidden());
    }

    @Test void aiScopes() throws Exception {
        var body=Map.of("requestId","r1","sceneCode","ASSIGN","schemaVersion","1","input",Map.of("candidates",List.of(Map.of("equipmentRef","E1","load",0))));
        String path="/internal/v1/ai/structured";
        mvc.perform(post(path).header("X-Service-Token",SHEN).contentType("application/json").content(JSON.writeValueAsBytes(body)))
                .andExpect(status().isForbidden());
        assertThat(data(post(path).header("X-Service-Token",LI).contentType("application/json")
                .content(JSON.writeValueAsBytes(body))).at("/output/equipmentRef").asText()).isEqualTo("E1");
    }

    private ResultActions liRequest(String scene,Map<String,?> input) throws Exception {
        var body=Map.of("requestId","li-test","sceneCode",scene,"schemaVersion","1","input",input);
        return mvc.perform(post("/internal/v1/ai/structured").header("X-Service-Token",LI)
                .contentType("application/json").content(JSON.writeValueAsBytes(body)));
    }

    @Test void liRequiredRows() throws Exception {
        for (var rows:List.of(List.of(),List.of("E1"),List.of(Map.of("equipmentRef"," "))))
            liRequest("ASSIGN",Map.of("candidates",rows)).andExpect(status().isBadRequest());
        liRequest("DIAGNOSIS",Map.of("results",List.of(Map.of("name","A","value","1"),Map.of("name","B"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        liRequest("PHARMACY_REVIEW",Map.of("items",List.of(Map.of("drugName",12))))
                .andExpect(status().isBadRequest());
    }

    @Test void liOutputContract() throws Exception {
        liRequest("DIAGNOSIS",Map.of("results",List.of(Map.of("name","演示项","value","1"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.output.evidence").value("演示项"))
                .andExpect(jsonPath("$.data.promptVersion").value("diagnosis-v3"));
        liRequest("PHARMACY_REVIEW",Map.of("items",List.of(Map.of("drugName","demo"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.promptVersion").value("pharmacy_review-v3"))
                .andExpect(jsonPath("$.data.output.aiSuggestion").value("UNCHECKED"));
        for (String marker:List.of("bad-enum","long-note","bad-json","force-pass"))
            liRequest("PHARMACY_REVIEW",Map.of("items",List.of(Map.of("drugName",marker))))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(46001));
        liRequest("ASSIGN",Map.of("candidates",List.of(Map.of("equipmentRef","E2"))))
                .andExpect(status().isUnprocessableEntity());
        liRequest("ASSIGN",Map.of("candidates",List.of(Map.of("equipmentRef","offline"))))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value(41008));
    }

    String openSession(String token) throws Exception {
        String key=UUID.randomUUID().toString();
        var body=Map.of("patientId",2001);
        var s=data(json(post(T+"/sessions"),token,body).header("Idempotency-Key",key));
        assertThat(data(json(post(T+"/sessions"),token,body).header("Idempotency-Key",key))).isEqualTo(s);
        mvc.perform(json(post(T+"/sessions"),token,Map.of("patientId",2001,"title","different"))
                .header("Idempotency-Key",key)).andExpect(status().isConflict());
        return T+"/sessions/"+s.get("sessionId").asText();
    }
    String send(String session,String token,String text) throws Exception {
        var input=Map.of("clientMessageId",UUID.randomUUID().toString(),"content",text);
        var a=data(json(post(session+"/messages"),token,input));
        assertThat(data(json(post(session+"/messages"),token,input))).isEqualTo(a);
        var async=mvc.perform(get(a.path("streamUrl").asText()).header("Authorization",token))
                .andExpect(request().asyncStarted()).andReturn();
        async.getAsyncResult(9000);
        return async.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
    @Test void followUpRequiresRescreening() throws Exception {
        String token=login("demo_patient"), session=openSession(token);
        assertThat(send(session,token,"duration-ask")).contains("event:delta","持续多久","event:done");
        var state=data(get(session+"/symptoms").header("Authorization",token));
        assertThat(state.at("/risk/nextStep").asText()).isEqualTo("NEED_MORE_INFO");
        String id=state.at("/items/0/symptomId").asText();
        mvc.perform(json(post(session+"/symptoms/confirm"),token,Map.of("inputVersion",1,"symptomIds",List.of(id))))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(json(patch(T+"/symptoms/"+id),token,Map.of("inputVersion",1,"duration","一天")))
                .andExpect(status().isUnprocessableEntity());
        assertThat(send(session,token,"一天")).contains("event:done");
        var next=data(get(session+"/symptoms").header("Authorization",token));
        assertThat(next.at("/risk/actionType").asText()).isEqualTo("CONTINUE");
        assertThat(next.path("items").size()).isEqualTo(1);
        assertThat(next.path("inputVersion").asInt()).isEqualTo(2);
    }
    @Test void repeatedQuestionsAreBounded() throws Exception {
        String token=login("demo_patient"), session=openSession(token);
        for (int i=0;i<3;i++) assertThat(send(session,token,"round-"+i+"-ask")).contains("持续多久");
        assertThat(send(session,token,"last-ask")).contains("HANDOFF").doesNotContain("持续多久");
    }
    @Test void handoffWinsOverQuestionAndFailuresAreDistinct() throws Exception {
        String token=login("demo_patient"), session=openSession(token);
        assertThat(send(session,token,"unclear-test-ask")).contains("HANDOFF").doesNotContain("持续多久");
        mvc.perform(json(post(session+"/symptoms"),token,Map.of("inputVersion",1,"symptomName","演示","presenceStatus","PRESENT")))
                .andExpect(status().isUnprocessableEntity());
        assertThat(send(openSession(token),token,"urgent-test-ask")).contains("STOP_ROUTINE");
        String failed=openSession(token);
        assertThat(send(failed,token,"offline")).contains("event:error");
        assertThat(data(get(failed+"/symptoms").header("Authorization",token)).at("/risk/nextStep").asText())
                .isEqualTo("SERVICE_UNAVAILABLE");
    }
    @Test void knowledgeUsesAffirmedSymptomsAndRejectsInventedReferences() throws Exception {
        String token=login("demo_patient");
        for (String flag:List.of("PRESENT","DENIED","bad-ref")) {
            String session=openSession(token);
            var ids=new ArrayList<String>();
            int version=0;
            for (String name:List.of("鼻塞",flag.equals("bad-ref")?flag:"流鼻涕")) {
                var item=data(json(post(session+"/symptoms"),token,Map.of("inputVersion",version++,
                        "symptomName",name,"presenceStatus",ids.isEmpty()?"PRESENT":flag.equals("DENIED")?"DENIED":"PRESENT")));
                ids.add(item.at("/symptom/symptomId").asText());
                for (int i=0;i<80 && !data(get(session+"/symptoms").header("Authorization",token)).path("risk").isObject();i++)
                    Thread.sleep(25);
            }
            data(json(post(session+"/symptoms/confirm"),token,Map.of("inputVersion",2,"symptomIds",ids)));
            var created=data(json(post(session+"/results"),token,Map.of("inputVersion",2)).header("Idempotency-Key",UUID.randomUUID().toString()));
            var result=awaitResult(created.get("resultId").asLong(),token);
            if (flag.equals("bad-ref")) assertThat(result.path("appointmentEnabled").asBoolean()).isFalse();
            else {
                assertThat(result.path("appointmentEnabled").asBoolean()).isTrue();
                assertThat(result.path("directions").size()).isEqualTo(flag.equals("PRESENT")?1:0);
                if (flag.equals("PRESENT")) assertThat(result.at("/directions/0/name").asText()).isEqualTo("普通感冒");
            }
        }
    }
    @Test void routineAndExpiry() throws Exception {
        String token=login("demo_patient");
        String session=openSession(token);
        mvc.perform(get(session).header("Authorization",login("demo_doctor"))).andExpect(status().isNotFound());
        assertThat(send(session,token,"演示症状")).contains("event:delta","event:done").doesNotContain("hidden");
        var symptoms=data(get(session+"/symptoms").header("Authorization",token));
        String id=symptoms.at("/items/0/symptomId").asText();
        mvc.perform(json(post(session+"/symptoms/confirm"),token,Map.of("inputVersion",0,"symptomIds",List.of(id))))
                .andExpect(status().isConflict());
        data(json(post(session+"/symptoms/confirm"),token,Map.of("inputVersion",1,"symptomIds",List.of(id))));
        var created=data(json(post(session+"/results"),token,Map.of("inputVersion",1)).header("Idempotency-Key",UUID.randomUUID().toString()));
        Long rid=created.get("resultId").asLong();
        var result=awaitResult(rid,token);
        assertThat(result.get("appointmentEnabled").asBoolean()).isTrue();
        assertThat(gateway.validateRecommendation(rid,2001L,201L,3001L,1002L).valid()).isTrue();
        assertThat(gateway.validateRecommendation(rid,2002L,201L,3001L,1002L).valid()).isFalse();
        assertThat(gateway.validateRecommendation(rid,2001L,999L,null,1002L).valid()).isFalse();
        var order=Map.of("patientId","2001","scheduleId","4101","slotId","5001","sourceType","AI_TRIAGE",
                "sourceId",rid.toString(),"selectionMode","DOCTOR","recommendedDoctorId","3001");
        var booked=data(json(post("/api/v1/registration/orders"),token,order).header("Idempotency-Key","triage-book"));
        assertThat(booked.path("status").asText()).isEqualTo("PENDING_PAYMENT");
        db.update("UPDATE triage_result SET expires_at=? WHERE id=?",java.time.LocalDateTime.of(2001,1,1,0,0),rid);
        assertThat(gateway.validateRecommendation(rid,2001L,201L,null,1002L).reasonCode()).isEqualTo("EXPIRED");
    }
    JsonNode awaitResult(Long id,String token) throws Exception {
        for (int n=0;n<80;n++) {
            var row=data(get(T+"/results/"+id).header("Authorization",token));
            if (!row.path("resultStatus").asText().equals("GENERATING")) return row;
            Thread.sleep(60);
        }
        throw new AssertionError("generation timeout");
    }
    @Test void manualInputAndInvalidDepartment() throws Exception {
        String token=login("demo_patient"), session=openSession(token);
        var item=data(json(post(session+"/symptoms"),token,
                Map.of("inputVersion",0,"symptomName","invalid-dept","presenceStatus","PRESENT")));
        var symptom=item.at("/symptom/symptomId").asText();
        for(int n=0;n<60;n++){
            if (!data(get(session+"/symptoms").header("Authorization",token)).path("risk").isNull()) break;
            Thread.sleep(80);
        }
        data(json(post(session+"/symptoms/confirm"),token,Map.of("inputVersion",1,"symptomIds",List.of(symptom))));
        var created=data(json(post(session+"/results"),token,Map.of("inputVersion",1)).header("Idempotency-Key","invalid-dept"));
        var result=awaitResult(created.get("resultId").asLong(),token);
        assertThat(result.get("resultStatus").asText()).isEqualTo("FAILED");
        assertThat(result.path("appointmentEnabled").asBoolean()).isFalse();
        data(json(patch(T+"/symptoms/"+symptom),token,Map.of("inputVersion",1,"duration","一天")));
        data(delete(T+"/symptoms/"+symptom).param("inputVersion","2").header("Authorization",token));
        data(post(session+"/close").header("Authorization",token));
    }

    @Test void urgentEvidenceSurvivesReloadWithoutInventedFacts() throws Exception {
        String token=login("demo_patient"), session=openSession(token);
        String text="evidence-test 腹痛，没有胸痛";
        assertThat(send(session,token,text)).contains("event:risk","STOP_ROUTINE").doesNotContain("event:delta");
        var risk=data(get(session+"/symptoms").header("Authorization",token)).path("risk");
        assertThat(risk.path("riskLevel").asText()).isEqualTo("URGENT");
        assertThat(risk.path("riskReason").asText()).contains("持续时间");
        assertThat(risk.path("riskEvidence").size()).isEqualTo(1);
        assertThat(risk.at("/riskEvidence/0").asText()).isEqualTo(text);
        assertThat(risk.path("missingInformation").size()).isEqualTo(2);
        assertThat(risk.path("recommendedDepartment").asText()).isEqualTo("急诊科");
        assertThat(risk.path("allowRoutineRegistration").asBoolean(true)).isFalse();
        data(post(T+"/risks/"+risk.get("riskRecordId").asText()+"/acknowledge").header("Authorization",token));
        assertThat(data(get(session+"/symptoms").header("Authorization",token)).at("/risk/riskEvidence")).isEqualTo(risk.get("riskEvidence"));
        assertThat(send(openSession(token),token,"emergency-minimal")).contains("EMERGENCY","STOP_ROUTINE");
    }

    @Test void risksAndFailures() throws Exception {
        String token=login("demo_patient");
        String session=openSession(token);
        assertThat(send(session,token,"urgent-test")).contains("event:risk","STOP_ROUTINE","event:done");
        var risk=data(get(session+"/symptoms").header("Authorization",token)).at("/risk/riskRecordId").asText();
        data(post(T+"/risks/"+risk+"/acknowledge").header("Authorization",token));
        mvc.perform(json(post(session+"/results"),token,Map.of("inputVersion",1)).header("Idempotency-Key","risk"))
                .andExpect(status().isUnprocessableEntity());
        assertThat(send(openSession(token),token,"offline")).contains("event:error","41008");
    }
}
