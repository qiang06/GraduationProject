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
 *
 * <p>坑：分页插件从 MyBatis-Plus 3.5.9 起把 count 优化拆到了 {@code mybatis-plus-jsqlparser}
 * 独立包，pom 里少那个依赖时本类能编译通过，但运行时所有分页查询都会抛异常或退化成全表查询。
 * 另外 {@code DbType.MYSQL} 必须显式指定，否则方言靠猜，某些语句会被拼成 SQL Server 的写法。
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
     *
     * @return 装好分页内拦截器的插件容器，由 MyBatis-Plus 自动挂到 SqlSessionFactory 上
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        // 插件容器：可以 add 多个内拦截器，执行顺序按加入顺序，分页必须放在其它改写 SQL 的插件之后
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        // 指定方言为 MySQL，构造时就绑定，避免运行期再做数据库类型探测
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        // 页码越界时返回空结果而不是跳回第一页，这是无限滚动能正常收敛到「没有更多了」的前提
        pagination.setOverflow(false);
        // 单页最多 50 条；列表前端默认 10 条、管理端最多 20 条，留出余量同时挡住恶意的超大 size
        pagination.setMaxLimit(50L);
        // 把分页拦截器挂进容器，MyBatis-Plus 启动时会读取它改写 SQL（拼 LIMIT 并生成 count 语句）
        interceptor.addInnerInterceptor(pagination);
        // 返回容器交给 Spring 管理，全应用只此一份
        return interceptor;
    }
}
