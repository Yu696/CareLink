package org.carelink.yu.file;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.zip.ZipInputStream;
import org.carelink.common.*;
import org.carelink.yu.auth.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileService {
    public record FileView(Long fileId, String originalName, long fileSize, String contentType,
                           String bizType, Long bizId, Instant createTime) {}
    public record Stored(FileView file, String storageName, Long uploaderId) {
        public Long fileId() { return file.fileId(); }
    }
    private static final Map<String,Set<String>> TYPES = Map.of(
            "AVATAR", Set.of("png","jpg","jpeg"),
            "SCHEDULE_IMPORT", Set.of("csv","xlsx"),
            "REPORT", Set.of("pdf","png","jpg","jpeg","txt","json"),
            "EMR_ARCHIVE", Set.of("pdf","json"),
            "EMR_ATTACHMENT", Set.of("pdf","png","jpg","jpeg"),
            "RAG_DOCUMENT", Set.of("pdf","txt","md","json"));
    // REPORT uploads are attributed to the authenticated Li service, never a guessed staff account.
    static final long LI_SERVICE_UPLOADER=0L;
    private static final Map<String,ServiceIdentity> INTERNAL = Map.of(
            "EMR_ARCHIVE",ServiceIdentity.SHEN,"EMR_ATTACHMENT",ServiceIdentity.SHEN,
            "RAG_DOCUMENT",ServiceIdentity.SHEN,"REPORT",ServiceIdentity.LI);

    static void requireInternalType(ServiceIdentity caller,String type) {
        if (INTERNAL.get(type)!=caller) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
    }
    private final Path root;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public FileService(@Value("${carelink.files-root}") String path, JdbcTemplate db, ObjectMapper json) {
        root=Path.of(path).toAbsolutePath().normalize();
        this.db=db;
        this.json=json;
    }

    @Transactional
    public Stored save(MultipartFile file, String bizType, Long bizId, Long actor) {
        boolean report="REPORT".equals(bizType);
        if (report && !Long.valueOf(LI_SERVICE_UPLOADER).equals(actor)) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        if (actor == null || (!report && actor<=0) ||
                bizId != null && bizId <= 0 || bizType == null || !TYPES.containsKey(bizType))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (INTERNAL.containsKey(bizType)) {
            requireInternalType(ServiceIdentity.current(),bizType);
            if (bizId == null || (!report &&
                    db.queryForObject("SELECT COUNT(*) FROM sys_user WHERE id=? AND deleted=0 AND status='ENABLED'",Integer.class,actor)!=1))
                throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        } else {
            var user=SecurityUtils.currentUser();
            if (!actor.equals(user.userId()) || !user.hasRole("ADMIN") &&
                    (!bizType.equals("AVATAR") || bizId!=null && !bizId.equals(actor)))
                throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        }
        if (file.isEmpty()) throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (file.getSize()>10*1024*1024) throw new BusinessException(ErrorCode.COMMON_TOO_LARGE);
        String name=file.getOriginalFilename();
        if (report && "report".equals(name)) name+="."+reportExtension(file);
        if (name==null || name.length()>255 || name.matches("(?s).*[\\\\/\\p{Cntrl}].*") || name.lastIndexOf('.')<1)
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        if (!TYPES.get(bizType).contains(ext)) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String mime=verify(file,ext,report);
        String key=UUID.randomUUID().toString();
        Path target=path(key);
        try {
            Files.createDirectories(root);
            try (InputStream in=file.getInputStream()) { Files.copy(in,target); }
        } catch (IOException e) {
            discard(target);
            throw new BusinessException(ErrorCode.UNAVAILABLE);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCompletion(int status) { if (status==STATUS_ROLLED_BACK) discard(target); }
        });
        Long id=IdWorker.getId();
        db.update("""
            INSERT INTO sys_file(id,original_name,storage_name,storage_path,file_size,content_type,biz_type,biz_id,uploader_id)
            VALUES(?,?,?,?,?,?,?,?,?)
            """,id,name,key,key,file.getSize(),mime,bizType,bizId,actor);
        return get(id,false);
    }

    // ExamReportClient sends a ByteArrayResource named "report" without its original extension.
    private String reportExtension(MultipartFile file) {
        try (var in=file.getInputStream()) {
            byte[] prefix=in.readNBytes(5);
            if (Arrays.equals(prefix,"%PDF-".getBytes(StandardCharsets.US_ASCII))) return "pdf";
            if (prefix.length>=2 && prefix[0]==(byte)0xff && prefix[1]==(byte)0xd8) return "jpg";
            if (prefix.length>=4 && prefix[0]==(byte)0x89 && prefix[1]=='P' && prefix[2]=='N' && prefix[3]=='G') return "png";
            return "txt";
        } catch (IOException e) { throw new BusinessException(ErrorCode.COMMON_INVALID); }
    }

    private String verify(MultipartFile file,String ext,boolean report) {
        try {
            byte[] bytes=file.getBytes();
            switch(ext) {
                case "png","jpg","jpeg" -> {
                    try (var image=javax.imageio.ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                        var readers=javax.imageio.ImageIO.getImageReaders(image);
                        if (!readers.hasNext()) break;
                        var reader=readers.next();
                        try {
                            reader.setInput(image);
                            String expected=ext.equals("png")?"png":"jpeg";
                            if (!expected.equalsIgnoreCase(reader.getFormatName()) ||
                                    (long)reader.getWidth(0)*reader.getHeight(0)>16_000_000) break;
                            return "image/"+expected;
                        } finally { reader.dispose(); }
                    }
                }
                case "pdf" -> {
                    if (new String(bytes,0,Math.min(5,bytes.length),StandardCharsets.US_ASCII).equals("%PDF-")) return "application/pdf";
                }
                case "xlsx" -> {
                    try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))) {
                        boolean book=false, sheet=false;
                        int count=0;
                        long remaining=48L*1024*1024;
                        for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
                            if (++count>2000 || entry.getName().contains("..") || entry.getName().startsWith("/")
                                    || entry.getName().contains("\\") || entry.getName().toLowerCase(java.util.Locale.ROOT).endsWith("vbaproject.bin"))
                                throw new IOException();
                            book |= entry.getName().equals("xl/workbook.xml");
                            sheet |= entry.getName().startsWith("xl/worksheets/sheet");
                            byte[] buffer=new byte[8192];
                            for(int n;(n=zip.read(buffer))!=-1;) if ((remaining-=n)<0) throw new IOException();
                        }
                        if (count<=2000 && book && sheet) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                    }
                }
                default -> {
                    String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                    if (text.isBlank() || text.contains("\0")) break;
                    if (report && ext.equals("txt") && text.chars().anyMatch(c -> Character.isISOControl(c) && !Character.isWhitespace(c))) break;
                    if (ext.equals("json")) {
                        json.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(text);
                        return "application/json";
                    }
                    return ext.equals("csv")?"text/csv":"text/plain";
                }
            }
        } catch (IOException | IllegalArgumentException ignored) { }
        throw new BusinessException(ErrorCode.COMMON_INVALID,"文件内容与格式不符");
    }

    private Path path(String key) {
        if (key==null || !key.matches("[a-f0-9-]{36}") || Files.isSymbolicLink(root.resolve(key)))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        return root.resolve(key);
    }
    private void discard(Path file) {
        try { Files.deleteIfExists(file); }
        catch (IOException e) { org.slf4j.LoggerFactory.getLogger(FileService.class).warn("待清理未引用文件"); }
    }
    private Stored get(Long id,boolean lock) {
        return db.query("SELECT * FROM sys_file WHERE id=? AND deleted=0"+(lock?" FOR UPDATE":""),
                (r,n)->new Stored(new FileView(r.getLong("id"),r.getString("original_name"),r.getLong("file_size"),
                        r.getString("content_type"),r.getString("biz_type"),r.getObject("biz_id",Long.class),
                        r.getObject("create_time",LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                        r.getString("storage_name"),r.getLong("uploader_id")),id).stream().findFirst()
                .orElseThrow(()->new BusinessException(ErrorCode.COMMON_NOT_FOUND));
    }
    public Stored own(Long id) {
        var row=get(id,false);
        var user=SecurityUtils.currentUser();
        boolean avatar=row.file.bizType.equals("AVATAR") &&
                db.queryForObject("SELECT COUNT(*) FROM sys_user WHERE avatar=? AND deleted=0 AND status='ENABLED'",Integer.class,id)>0;
        if (INTERNAL.containsKey(row.file.bizType) || !user.hasRole("ADMIN") &&
                (!row.file.bizType.equals("AVATAR") || !avatar && !row.uploaderId.equals(user.userId())))
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        return row;
    }
    public Stored internal(Long id,String type,Long bizId) {
        requireInternalType(ServiceIdentity.current(),type);
        var row=get(id,false);
        if (!row.file.bizType.equals(type) || !bizId.equals(row.file.bizId))
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        return row;
    }
    public void requireAvatar(Long id,Long userId) {
        var row=get(id,true);
        if (!row.file.bizType.equals("AVATAR") || row.file.bizId!=null && !row.file.bizId.equals(userId))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
    }
    byte[] bytes(Stored row) {
        try { return Files.readAllBytes(path(row.storageName)); }
        catch (IOException e) { throw new BusinessException(ErrorCode.COMMON_NOT_FOUND); }
    }
    public byte[] read(String key,Long actor) {
        if (!SecurityUtils.userId().equals(actor)) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        var id=db.query("SELECT id FROM sys_file WHERE storage_name=? AND deleted=0",(r,n)->r.getLong(1),key)
                .stream().findFirst().orElseThrow(()->new BusinessException(ErrorCode.COMMON_NOT_FOUND));
        return bytes(own(id));
    }
    @Transactional
    public void delete(Long id) {
        var row=get(id,true);
        own(id);
        if (!SecurityUtils.currentUser().hasRole("ADMIN") && !row.uploaderId.equals(SecurityUtils.userId()))
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        if (db.queryForObject("SELECT COUNT(*) FROM sys_user WHERE avatar=? AND deleted=0",Integer.class,id)>0 ||
                row.file.bizType.equals("SCHEDULE_IMPORT") &&
                db.queryForObject("SELECT COUNT(*) FROM import_record WHERE file_url=?",Integer.class,row.storageName)>0)
            throw new BusinessException(ErrorCode.COMMON_CONFLICT,"文件仍被引用");
        db.update("UPDATE sys_file SET deleted=1 WHERE id=?",id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCommit() { discard(path(row.storageName)); }
        });
    }
}
