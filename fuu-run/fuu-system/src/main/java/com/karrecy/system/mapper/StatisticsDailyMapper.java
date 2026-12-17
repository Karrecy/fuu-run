package com.karrecy.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.time.LocalDate;
import org.apache.ibatis.annotations.Param;
import com.karrecy.common.core.domain.entity.StatisticsDaily;

/**
 * <p>
 * 每日数据统计表 Mapper 接口
 * </p>
 */
public interface StatisticsDailyMapper extends BaseMapper<StatisticsDaily> {
    StatisticsDaily profit(@Param("start") LocalDate start, @Param("end") LocalDate end);
    StatisticsDaily summarize(@Param("start") LocalDate start, @Param("end") LocalDate end);

}
