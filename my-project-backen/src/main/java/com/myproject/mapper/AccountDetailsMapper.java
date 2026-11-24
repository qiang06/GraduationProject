package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.AccountDetails;
import org.apache.ibatis.annotations.Mapper;

/**
 * 账号资料明细表 {@code db_account_details} 的数据访问层。
 *
 * <p>只用 MyBatis-Plus {@link BaseMapper} 自带的单表 CRUD，没有手写 SQL；
 * 资料行与账号行一一对应（都以 uid 为主键），所以注册时要同时插入两张表。
 */
@Mapper
public interface AccountDetailsMapper extends BaseMapper<AccountDetails> {
}
