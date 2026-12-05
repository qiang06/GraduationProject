package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.AccountDetails;
import org.apache.ibatis.annotations.Mapper;

/**
 * 账号资料明细表 {@code db_account_details} 的数据访问层。
 *
 * <p>只用 MyBatis-Plus {@link BaseMapper} 自带的单表 CRUD，没有手写 SQL；
 * 资料行与账号行一一对应（都以 uid 为主键），所以注册时要同时插入两张表。
 *
 * <p>调用方：{@code AccountServiceImpl.registerEmailAccount} 注册时随账号一起插入一行空资料；
 * {@code AccountDetailsServiceImpl} 读出后回填「个人设置」页面，保存时按 uid 覆盖。
 * 因为 uid 就是主键，写入统一走 {@code updateById}，不会出现同一个人两行资料的情况。
 *
 * <p>本表存的是<b>真实值</b>：某个字段对别人是否可见由 {@code db_account_privacy} 决定，
 * 过滤发生在 Service 组装 VO 的阶段，所以不要在这里提前把值清空或脱敏。
 */
@Mapper
public interface AccountDetailsMapper extends BaseMapper<AccountDetails> {
}
