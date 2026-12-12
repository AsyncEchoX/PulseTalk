package com.shanyangcode.userservice.utils;


import cn.hutool.core.util.StrUtil;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.http.Method;
import jakarta.annotation.Resource;
import lombok.SneakyThrows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
public class OssUtils {

    @Resource
    private MinioClient minioClient;

    @Value("${minio.url}")
    private String url;

    @SneakyThrows
    public String uploadUrl(String bucketName, String objectName, Integer expires) {
        return signedUrl(Method.PUT, bucketName, objectName, expires);
    }

    @SneakyThrows
    public String signedUrl(Method method, String bucketName, String objectName, int expires) {
        return minioClient.getPresignedObjectUrl(
                GetPresignedObjectUrlArgs.builder()
                        .method(method)
                        .bucket(bucketName)
                        .object(objectName)
                        .expiry(expires, TimeUnit.SECONDS)
                        .build());
    }

    public String downUrl(String bucketName, String fileName) {
        return url + StrUtil.SLASH + bucketName + StrUtil.SLASH + fileName;
    }

    public String objectName(String bucketName, String reference) {
        String prefix = downUrl(bucketName, "");
        if (reference == null || !reference.startsWith(prefix)) {
            return null;
        }
        String name = reference.substring(prefix.length());
        return name.isEmpty() ? null : name;
    }
}
