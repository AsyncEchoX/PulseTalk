package com.shanyangcode.realtimeservice.consumer;

import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.SessionTypeConstant;
import com.shanyangcode.common.model.dto.MessageRequest;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.InputStream;

/** 只从配置的私有桶读取当前发送者上传的图片，不请求用户提供的 URL。 */
@Service
public class AiImageReader {
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final String prefix;
    private final MinioClient minio;

    public AiImageReader(JdbcTemplate jdbc, @Value("${minio.url:${MINIO_URL:http://127.0.0.1:19000}}") String endpoint,
                         @Value("${minio.access-key:${MINIO_ACCESS_KEY:}}") String access,
                         @Value("${minio.secret-key:${MINIO_SECRET_KEY:}}") String secret) {
        this.jdbc = jdbc;
        String normalizedEndpoint = endpoint == null ? "" : endpoint.replaceAll("/+$", "");
        this.prefix = normalizedEndpoint + "/" + CommonConstant.BUCKET_NAME + "/";
        this.minio = access == null || access.isBlank() || secret == null || secret.isBlank() || normalizedEndpoint.isBlank() ? null
                : MinioClient.builder().endpoint(normalizedEndpoint).credentials(access, secret).build();
    }

    public byte[] read(MessageRequest request) throws Exception {
        String name = checkedName(request.getBody().getContent(), request.getSenderId());
        if (minio == null) throw new IllegalStateException("缺少 MinIO 配置");
        Boolean allowed = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM user_session u JOIN `session` s ON s.session_id=u.session_id
                    WHERE u.session_id=? AND u.user_id=? AND u.status=0 AND s.status=0 AND s.type=?)
                """, Boolean.class, request.getSessionId(), request.getSenderId(), SessionTypeConstant.ROBOT_TYPE);
        if (!Boolean.TRUE.equals(allowed)) throw new IllegalArgumentException("无权读取图片");
        try (InputStream input = minio.getObject(GetObjectArgs.builder()
                .bucket(CommonConstant.BUCKET_NAME).object(name).build())) {
            byte[] data = input.readNBytes(MAX_BYTES + 1);
            if (data.length == 0 || data.length > MAX_BYTES) throw new IllegalArgumentException("图片大小不符合要求");
            return data;
        }
    }

    String checkedName(String reference, Long sender) {
        if (sender == null || reference == null || !reference.startsWith(prefix + "chat_" + sender + "_")) {
            throw new IllegalArgumentException("无效的图片引用");
        }
        String name = reference.substring(prefix.length());
        if (!name.matches("chat_[0-9]+_[0-9]+_[^/\\\\\\p{Cntrl}]+")) {
            throw new IllegalArgumentException("无效的图片名称");
        }
        return name;
    }
}
