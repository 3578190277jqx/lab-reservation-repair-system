package com.lab;

import java.io.File;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

/** 独立 JVM，不共享 Sa-Token 静态状态、线程池和本地锁。随父进程关闭标准输入退出。 */
final class SecondBackend implements AutoCloseable {
    private final Process process;
    private final Path portFile;
    SecondBackend() throws Exception {
        portFile=Files.createTempFile(Paths.get("target"),"second-", ".port").toAbsolutePath();
        String java=System.getProperty("java.home")+File.separator+"bin"+File.separator+"java";
        // 子进程仅加载启动器与正式应用，避免 Spring 扫描其他测试的虚拟 Bean。
        Path classes=Paths.get("target","twin-launcher").toAbsolutePath();
        Path launcher=classes.resolve("com/lab/SecondBackend.class");
        Files.createDirectories(launcher.getParent());
        try(java.io.InputStream in=SecondBackend.class.getResourceAsStream("SecondBackend.class")){
            Files.copy(in,launcher,StandardCopyOption.REPLACE_EXISTING);
        }
        String cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        String testRoot=Paths.get(SecondBackend.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        cp=cp.replace(testRoot,classes.toString());
        ProcessBuilder builder=new ProcessBuilder(java,"-Xms96m","-Xmx384m","-XX:ActiveProcessorCount=2",
                "-Duser.timezone=Asia/Shanghai","-cp",cp,
                SecondBackend.class.getName(),portFile.toString());
        builder.redirectErrorStream(true).redirectOutput(new File("target/second-backend.log"));
        process=builder.start();
    }
    String address() throws Exception {
        for(int i=0;i<450 && process.isAlive();i++){
            String port=new String(Files.readAllBytes(portFile),"UTF-8").trim();
            if(port.matches("[0-9]+")) return "http://127.0.0.1:"+port;
            Thread.sleep(100);
        }
        throw new IllegalStateException("第二实例启动失败，检查 target/second-backend.log");
    }
    public void close() throws Exception {
        process.getOutputStream().close();
        if(!process.waitFor(12,TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
        Files.deleteIfExists(portFile);
    }
    public static void main(String[] args) throws Exception {
        String db=System.getenv("MYSQL_DATABASE");
        if(!"true".equals(System.getenv("LAB_REAL_HTTP_TEST")) || db==null || !db.matches("labit[a-f0-9]{12}")
                || !db.equals(System.getenv("MYSQL_USERNAME")) || !"16389".equals(System.getenv("REDIS_PORT")))
            throw new IllegalStateException("必须使用专用测试环境");
        try(ServletWebServerApplicationContext context=(ServletWebServerApplicationContext) SpringApplication.run(
                LabApplication.class,"--server.address=127.0.0.1","--server.port=0",
                "--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/"+db+"?connectionTimeZone=GMT%2B08:00&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true",
                "--spring.datasource.username="+db,"--spring.redis.host=127.0.0.1","--spring.redis.port=16389",
                "--app.reservation.scheduling-enabled=true","--app.reservation.scan-delay-ms=1000","--app.reservation.pending-delay-ms=1000",
                "--app.reservation.scan-initial-delay-ms=500","--app.recovery.email-enabled=false",
                "--app.ai.baidu.enabled=false","--app.ai.qwen.enabled=false","--assistant.enabled=false")){
            Files.write(Paths.get(args[0]),Integer.toString(context.getWebServer().getPort()).getBytes("UTF-8"));
            System.in.read();
        }
    }
}
