package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Account;
import org.apache.ibatis.annotations.Mapper;

/**
 * 账号主表 {@code db_account} 的数据访问层。
 *
 * <p>只用 {@link BaseMapper} 自带的 CRUD：账号查询大多按 {@code username} 或
 * {@code email} 走 LambdaQueryWrapper 条件查询，无需手写 SQL。
 */
@Mapper
public interface AccountMapper extends BaseMapper<Account> {

}
