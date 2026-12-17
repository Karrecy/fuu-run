package com.karrecy.admin.schedule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.karrecy.common.constant.CacheNames;
import com.karrecy.common.core.domain.entity.StatisticsDaily;
import com.karrecy.common.utils.BigDecimalUtils;
import com.karrecy.common.utils.redis.RedisUtils;
import com.karrecy.system.mapper.StatisticsDailyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

@Component
@RequiredArgsConstructor
public class StatisticsService {
    private final StatisticsDailyMapper statistics;

    @Scheduled(cron = "0 0 1 * * ?", zone = "Asia/Shanghai")
    @Transactional(rollbackFor = Exception.class)
    public void generateDailyStatistics() {
        LocalDate end = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        LocalDate start = end.minusDays(1);
        StatisticsDaily row = statistics.summarize(start, end);
        StatisticsDaily profit = statistics.profit(start, end);
        row.setCreateTime(start);
        row.setPlatformProfit(profit.getPlatformProfit());
        row.setRunnerProfit(profit.getRunnerProfit());
        row.setAgentProfit(profit.getAgentProfit());
        row.setCompletionRate(rate(row.getCompletedOrders(), row.getTotalOrders()));
        row.setDeliveryRate(rate(row.getDeliveryOrders(), row.getTotalOrders()));
        row.setPurchaseRate(rate(row.getPurchaseOrders(), row.getTotalOrders()));
        row.setUniversalRate(rate(row.getUniversalOrders(), row.getTotalOrders()));
        String day = start.toString();
        row.setActiveRunners((int) RedisUtils.getAUCount(day, CacheNames.DAILY_AU_RUNNER));
        row.setActiveUsers((int) RedisUtils.getAUCount(day, CacheNames.DAILY_AU_USER));
        row.setUniqueVisitors((int) RedisUtils.getUVCount(day));
        row.setTotalVisits((int) RedisUtils.getAtomicValue(CacheNames.DAILY_TOTAL_VISITS + day));
        statistics.delete(new LambdaQueryWrapper<StatisticsDaily>().eq(StatisticsDaily::getCreateTime, start));
        statistics.insert(row);
    }

    private BigDecimal rate(int count, int total) {
        return total == 0 ? BigDecimal.ZERO : BigDecimalUtils.divide(BigDecimal.valueOf(count), BigDecimal.valueOf(total));
    }
}
