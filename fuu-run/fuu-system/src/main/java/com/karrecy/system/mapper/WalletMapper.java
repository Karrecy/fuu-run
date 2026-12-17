package com.karrecy.system.mapper;

import com.karrecy.system.domain.po.Wallet;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;

/**
 * <p>
 * 用户账户表 Mapper 接口
 * </p>
 */
public interface WalletMapper extends BaseMapper<Wallet> {

    @Update("UPDATE wallet SET balance = balance + #{amount}, update_time = NOW() WHERE uid = #{uid}")
    int credit(@Param("uid") Long uid, @Param("amount") BigDecimal amount);

    @Select("SELECT * FROM wallet WHERE uid = #{uid} FOR UPDATE")
    Wallet lock(@Param("uid") Long uid);

}
