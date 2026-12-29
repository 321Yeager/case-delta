package cn.casedelta;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 启动本地接口变更分析与测试用例增量生成工作台。
 * @author Codex
 * @since 2026-12-24
 */
@SpringBootApplication
public class CaseDeltaApplication {

    /**
     * 启动内嵌 Web 服务。
     * @param args Spring Boot 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(CaseDeltaApplication.class, args);
    }
}
