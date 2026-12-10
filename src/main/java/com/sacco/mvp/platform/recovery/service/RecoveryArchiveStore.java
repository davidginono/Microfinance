package com.sacco.mvp.platform.recovery.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;

@Component
@RequiredArgsConstructor
public class RecoveryArchiveStore {
    private final RecoverySettings settings;

    public void put(String store,String key,Path encrypted) throws IOException {
        String prefix=prefix(store);
        if (type(prefix).equals("filesystem")) {
            Path destination=path(prefix,key);
            Path temp=Files.createTempFile(destination.getParent(),"recovery-",".part");
            try {
                Files.copy(encrypted,temp,StandardCopyOption.REPLACE_EXISTING);
                try (var channel=java.nio.channels.FileChannel.open(temp,java.nio.file.StandardOpenOption.WRITE)) {
                    channel.force(true);
                }
                Files.move(temp,destination,StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
            return;
        }
        try (var client=s3(prefix)) {
            client.putObject(PutObjectRequest.builder().bucket(settings.required(prefix+"bucket"))
                .key(objectKey(prefix,key)).contentType("application/octet-stream").ifNoneMatch("*").build(),
                RequestBody.fromFile(encrypted));
        }
    }

    public void get(String store,String key,Path destination,long maximum) throws IOException {
        String prefix=prefix(store);
        if (type(prefix).equals("filesystem")) {
            var source=path(prefix,key);
            if (Files.isSymbolicLink(source) || Files.size(source)>maximum) throw new IOException("Invalid stored archive");
            try (var input=Files.newInputStream(source);var output=Files.newOutputStream(destination)) {
                RecoveryStreams.copy(input,output,maximum);
            }
            return;
        }
        try (var client=s3(prefix);
             var input=client.getObject(GetObjectRequest.builder().bucket(settings.required(prefix+"bucket"))
                 .key(objectKey(prefix,key)).build());
             var output=Files.newOutputStream(destination)) {
            if (input.response().contentLength()>maximum) {
                input.abort();
                throw new IOException("Invalid stored archive length");
            }
            RecoveryStreams.copy(input,output,maximum);
        }
    }

    private String type(String prefix) {
        String type=settings.required(prefix+"type");
        if (!type.equals("filesystem") && !type.equals("s3")) throw new IllegalStateException("Invalid archive storage type");
        return type;
    }

    private Path path(String prefix,String key) throws IOException {
        Path root=settings.path(prefix+"root");
        Files.createDirectories(root);
        return root.toRealPath().resolve(fileKey(key));
    }

    private static String prefix(String store) {
        return "stores."+RecoverySettings.identifier(store)+".";
    }

    private String objectKey(String prefix,String key) {
        String directory=settings.optional(prefix+"prefix","institution-recovery");
        if (!directory.matches("[a-zA-Z0-9/_-]{1,96}") || directory.startsWith("/") || directory.endsWith("/"))
            throw new IllegalStateException("Invalid archive prefix");
        return directory+"/"+fileKey(key);
    }

    private static String fileKey(String key) {
        if (key==null || !key.matches("[a-f0-9-]{36}-[a-f0-9-]{36}\\.enc")) throw new IllegalArgumentException("Invalid archive key");
        return key;
    }

    private S3Client s3(String prefix) {
        var builder=S3Client.builder().region(Region.of(settings.required(prefix+"region")))
            .serviceConfiguration(S3Configuration.builder().chunkedEncodingEnabled(false).build())
            .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofMinutes(3))
                .apiCallAttemptTimeout(Duration.ofMinutes(2)).build());
        String endpoint=settings.optional(prefix+"endpoint","");
        if (!endpoint.isBlank()) {
            URI uri=URI.create(endpoint);
            boolean local="http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
            if ((!local && !"https".equals(uri.getScheme())) || uri.getHost()==null || uri.getUserInfo()!=null)
                throw new IllegalStateException("Archive endpoint requires HTTPS");
            builder.endpointOverride(uri).forcePathStyle(true);
        }
        return builder.build();
    }
}
