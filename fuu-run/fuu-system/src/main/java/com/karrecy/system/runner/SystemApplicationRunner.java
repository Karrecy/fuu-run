package com.karrecy.system.runner;

import com.karrecy.system.service.OssConfigService;
import com.karrecy.system.service.RuntimeSettings;
import cn.dev33.satoken.secure.BCrypt;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 初始化 system 模块对应业务数据
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class SystemApplicationRunner implements ApplicationRunner {

    private final OssConfigService ossConfigService;
    private final RuntimeSettings settings;
    private final JdbcTemplate db;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        settings.load();
        initializeAccount(100L, "FUU_ADMIN_INITIAL_PASSWORD");
        initializeAccount(226L, "FUU_AGENT_INITIAL_PASSWORD");
        ossConfigService.init();
        log.info("初始化OSS配置成功");
    }

    /** 仅初始化公开 SQL 的占位账号，重启不修改已设置的密码。 */
    private void initializeAccount(long uid, String variable) {
        Integer pending = db.queryForObject("SELECT COUNT(*) FROM user_pc WHERE uid=? AND password='!setup-required'", Integer.class, uid);
        if (pending == null || pending == 0) return;
        String password = System.getenv(variable);
        if (password == null || password.length() < 8 || password.length() > 20 || password.trim().isEmpty()) {
            log.warn("请设置 {} 为 8 到 20 位的初始密码，账号尚未初始化", variable);
            return;
        }
        db.update("UPDATE user_pc SET password=? WHERE uid=? AND password='!setup-required'",
                BCrypt.hashpw(password), uid);
    }
}
