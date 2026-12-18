package com.rushcrew.product.infrastructure.storage;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.product.domain.exception.ProductErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Slf4j
@Service
@RequiredArgsConstructor
public class ImageUploadService {

    private static final long MAX_SIZE = 5 * 1024 * 1024;

    private final S3Client s3Client;
    private final MinioProperties properties;

    public String upload(MultipartFile file) {
        validate(file);
        ImageType type = detectType(file);

        String key = "products/" + UUID.randomUUID() + type.extension;
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .contentType(type.contentType)
                .contentLength(file.getSize())
                .build();
            s3Client.putObject(request, RequestBody.fromInputStream(file.getInputStream(), file.getSize()));
        } catch (IOException | S3Exception e) {
            log.error("이미지 업로드 실패: key={}", key, e);
            throw new BusinessException(ProductErrorCode.IMAGE_UPLOAD_FAILED);
        }

        return properties.publicEndpoint() + "/" + properties.bucket() + "/" + key;
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ProductErrorCode.IMAGE_EMPTY);
        }
        if (file.getSize() > MAX_SIZE) {
            throw new BusinessException(ProductErrorCode.IMAGE_TOO_LARGE);
        }
    }

    private enum ImageType {
        JPEG("image/jpeg", ".jpg"),
        PNG("image/png", ".png"),
        WEBP("image/webp", ".webp"),
        GIF("image/gif", ".gif");

        private final String contentType;
        private final String extension;

        ImageType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }
    }

    // 파일 이름과 Content-Type 은 클라이언트가 마음대로 적을 수 있으므로 파일 앞부분 바이트로 판별한다
    private ImageType detectType(MultipartFile file) {
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(12);
        } catch (IOException e) {
            throw new BusinessException(ProductErrorCode.IMAGE_UPLOAD_FAILED);
        }

        String ascii = new String(head, StandardCharsets.ISO_8859_1);
        if (ascii.startsWith("\u00FF\u00D8\u00FF")) {
            return ImageType.JPEG;
        }
        if (ascii.startsWith("\u0089PNG")) {
            return ImageType.PNG;
        }
        if (ascii.startsWith("GIF8")) {
            return ImageType.GIF;
        }
        if (ascii.startsWith("RIFF") && ascii.startsWith("WEBP", 8)) {
            return ImageType.WEBP;
        }
        throw new BusinessException(ProductErrorCode.IMAGE_TYPE_NOT_SUPPORTED);
    }
}
