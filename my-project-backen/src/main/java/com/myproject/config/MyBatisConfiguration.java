package com.myproject.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 插件配置（当前只启用分页插件）。
 *
 * <p>项目里所有分页接口（帖子列表、评论、通知、教务通知、图书馆、管理端列表）
 * 都直接传 {@code Page} 对象，靠这里的 {@link PaginationInnerInterceptor} 自动拼
 * {@code LIMIT}；没有它分页参数会被忽略、一次查出全表。
 */
@Configuration
public class MyBatisConfiguration {

    /**
     * 注册分页拦截器。
     *
     * <ul>
     *   <li>{@code setOverflow(false)}：页码超过总页数时返回空列表，而不是回到第一页
     *       ——无限滚动的前端靠空列表判断「没有更多了」，回到第一页会导致列表反复重头加载；</li>
     *   <li>{@code setMaxLimit(50L)}：单页硬上限 50 条，防止前端传 {@code size=99999} 拖垮数据库。</li>
     * </ul>
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setOverflow(false);
        pagination.setMaxLimit(50L);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
