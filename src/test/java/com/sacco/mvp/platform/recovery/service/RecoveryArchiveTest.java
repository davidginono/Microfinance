package com.sacco.mvp.platform.recovery.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;

class RecoveryArchiveTest {
    @TempDir Path temporary;

    @Test void encryptedFramesDetectTamperingTruncationAndWrongInstitution() throws Exception {
        var key=new SecretKeySpec(new byte[32],"HmacSHA256");
        byte[] original=new byte[170000];
        new java.util.Random(27).nextBytes(original);
        var archive=new ByteArrayOutputStream();
        try (var encrypted=RecoveryEncryption.encrypt(archive,key,"institution-a")) {
            encrypted.write(original);
        }
        byte[] ciphertext=archive.toByteArray();
        assertThat(decrypt(ciphertext,key,"institution-a")).isEqualTo(original);
        assertThatThrownBy(()->decrypt(ciphertext,key,"institution-b")).isInstanceOf(java.io.IOException.class);
        assertThatThrownBy(()->decrypt(Arrays.copyOf(ciphertext,ciphertext.length-7),key,"institution-a"))
            .isInstanceOf(java.io.IOException.class);
        ciphertext[70000]^=1;
        assertThatThrownBy(()->decrypt(ciphertext,key,"institution-a")).hasMessage("Archive authentication failed");
    }

    @Test void s3CompatibleStoreSignsPrivatePutAndGetAndPreservesTheArchive() throws Exception {
        var bytes=new AtomicReference<byte[]>();
        var error=new AtomicReference<Throwable>();
        var fixture=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String key=UUID.randomUUID()+"-"+UUID.randomUUID()+".enc";
        fixture.createContext("/private/institution-recovery/"+key,exchange->{
            try (exchange) {
                try {
                    assertThat(exchange.getRequestHeaders().getFirst("Authorization")).startsWith("AWS4-HMAC-SHA256 ");
                    if (exchange.getRequestMethod().equals("PUT")) {
                        assertThat(exchange.getRequestHeaders().getFirst("If-None-Match")).isEqualTo("*");
                        bytes.set(exchange.getRequestBody().readAllBytes());
                        exchange.sendResponseHeaders(200,-1);
                    } else if (exchange.getRequestMethod().equals("GET") && bytes.get()!=null) {
                        exchange.sendResponseHeaders(200,bytes.get().length);
                        exchange.getResponseBody().write(bytes.get());
                    } else exchange.sendResponseHeaders(404,-1);
                } catch (Throwable failure) {
                    error.set(failure);
                    exchange.sendResponseHeaders(400,-1);
                }
            }
        });
        var properties=java.util.Map.of("aws.accessKeyId","fixture-access","aws.secretAccessKey","fixture-secret",
            "aws.requestChecksumCalculation","WHEN_REQUIRED");
        var originals=new java.util.HashMap<String,String>();
        properties.forEach((name,value)->originals.put(name,System.setProperty(name,value)));
        fixture.start();
        try {
            var environment=new MockEnvironment().withProperty("app.recovery.stores.object.type","s3")
                .withProperty("app.recovery.stores.object.bucket","private")
                .withProperty("app.recovery.stores.object.region","us-east-1")
                .withProperty("app.recovery.stores.object.endpoint","http://127.0.0.1:"+fixture.getAddress().getPort());
            var store=new RecoveryArchiveStore(new RecoverySettings(environment));
            Path original=temporary.resolve("original.enc"),download=temporary.resolve("download.enc");
            Files.writeString(original,"opaque encrypted fixture");
            store.put("object",key,original);
            store.get("object",key,download,1024);
            assertThat(error.get()).isNull();
            assertThat(Files.readAllBytes(download)).isEqualTo(Files.readAllBytes(original));
            assertThatThrownBy(()->store.get("object",key,download,3)).isInstanceOf(java.io.IOException.class);
        } finally {
            fixture.stop(0);
            originals.forEach((name,value)->{
                if (value==null) System.clearProperty(name);
                else System.setProperty(name,value);
            });
        }
    }

    private static byte[] decrypt(byte[] bytes,SecretKeySpec key,String binding) throws Exception {
        try (var input=RecoveryEncryption.decrypt(new ByteArrayInputStream(bytes),key,binding)) {
            return input.readAllBytes();
        }
    }
}
