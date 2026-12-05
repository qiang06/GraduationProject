package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Account;
import org.apache.ibatis.annotations.Mapper;

/**
 * 账号主表 {@code db_account} 的数据访问层。
 *
 * <p>只用 {@link BaseMapper} 自带的 CRUD：账号查询大多按 {@code username} 或
 * {@code email} 走 LambdaQueryWrapper 条件查询，无需手写 SQL。
 *
 * <p>调用方：登录时 {@code loadUserByUsername} 按「用户名或邮箱」查一行；
 * {@code JwtAuthorizeFilter} 对每个已登录请求都 {@code selectById} 读一次，用来取最新的
 * {@code role}/{@code banned}（权限以库为准，AGENTS.md 坑 15），所以这是全站最高频的查询之一。
 *
 * <p>写操作在 Service 层用 {@code update().eq(...).set(...)} 精准改单列，
 * 避免 {@code updateById} 拿半成品实体整行覆盖（例如只改密码时把 username 写成 null）。
 */
@Mapper
public interface AccountMapper extends BaseMapper<Account> {

}
