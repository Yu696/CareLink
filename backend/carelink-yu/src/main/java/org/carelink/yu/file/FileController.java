package org.carelink.yu.file;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.auth.ServiceIdentity;
import org.carelink.yu.config.RequestReplay;
import org.carelink.yu.file.FileService.FileView;
import org.slf4j.MDC;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
public class FileController {
    private final FileService files;
    private final RequestReplay replay;

    private Result<FileView> view(FileView file) { return Result.ok(file,MDC.get("traceId")); }
    private ResponseEntity<byte[]> download(FileService.Stored row) {
        var disposition=ContentDisposition.attachment().filename(row.file().originalName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(row.file().contentType()))
                .cacheControl(CacheControl.noStore()).header(HttpHeaders.CONTENT_DISPOSITION,disposition.toString())
                .body(files.bytes(row));
    }

    @PostMapping("/api/v1/files")
    public Result<FileView> upload(@RequestParam MultipartFile file, @RequestParam String bizType,
                                  @RequestParam(required=false) Long bizId) {
        return view(files.save(file,bizType,bizId,SecurityUtils.userId()).file());
    }

    @GetMapping("/api/v1/files/{id}")
    public Result<FileView> metadata(@PathVariable Long id) { return view(files.own(id).file()); }

    @GetMapping("/api/v1/files/{id}/download")
    public ResponseEntity<byte[]> bytes(@PathVariable Long id) { return download(files.own(id)); }

    @DeleteMapping("/api/v1/files/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        files.delete(id);
        return Result.ok(null,MDC.get("traceId"));
    }

    @PostMapping("/internal/v1/files")
    public Result<FileView> archive(@RequestParam MultipartFile file, @RequestParam String bizType,
            @RequestParam Long bizId, @RequestHeader(value="X-Actor-User-Id",required=false) Long actor,
            @RequestHeader("Idempotency-Key") String key) throws Exception {
        var caller=ServiceIdentity.current();
        FileService.requireInternalType(caller,bizType);
        if (caller==ServiceIdentity.SHEN && actor==null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        Long uploader=caller==ServiceIdentity.LI ? FileService.LI_SERVICE_UPLOADER : actor;
        var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.getBytes()));
        var input=Arrays.asList(file.getOriginalFilename(),bizType,bizId,hash);
        return view(replay.once(caller.name()+":COM-12:"+uploader,key,input,FileView.class,
                ()->files.save(file,bizType,bizId,uploader).file()));
    }

    @GetMapping("/internal/v1/files/{fileId}")
    public Result<FileView> metadata(@PathVariable Long fileId,@RequestParam String bizType,@RequestParam Long bizId) {
        return view(files.internal(fileId,bizType,bizId).file());
    }

    @GetMapping("/internal/v1/files/{fileId}/download")
    public ResponseEntity<byte[]> archiveBytes(@PathVariable Long fileId,@RequestParam String bizType,@RequestParam Long bizId) {
        return download(files.internal(fileId,bizType,bizId));
    }
}
