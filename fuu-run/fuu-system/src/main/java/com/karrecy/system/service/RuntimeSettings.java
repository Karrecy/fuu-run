package com.karrecy.system.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.karrecy.common.config.FuuConfig;
import com.karrecy.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class RuntimeSettings {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final FuuConfig active;

    public void load() throws JsonProcessingException {
        List<String> values = db.queryForList("SELECT settings FROM app_settings WHERE id = 1", String.class);
        if (!values.isEmpty()) apply(json.readValue(values.get(0), FuuConfig.class));
    }

    // 保存成功后再更新内存。发行版本始终来自应用包。
    public synchronized void save(FuuConfig next) throws JsonProcessingException {
        if (next.getCreditLowerLimit() > next.getCreditUpperLimit()) {
            throw new ServiceException("信用分下限不能大于上限");
        }
        next.setVersion(active.getVersion());
        db.update("INSERT INTO app_settings(id, settings) VALUES(1, ?) " +
                "ON DUPLICATE KEY UPDATE settings = VALUES(settings)", json.writeValueAsString(next));
        apply(next);
    }

    private void apply(FuuConfig next) {
        BeanUtils.copyProperties(next, active, "version");
    }
}
