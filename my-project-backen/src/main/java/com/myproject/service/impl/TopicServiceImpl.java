package com.myproject.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.TopicType;
import com.myproject.mapper.TopicTypeMapper;
import com.myproject.service.TopicService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 帖子分类实现。
 *
 * <p>只有「列出全部」这一个查询：分类是配置型数据（十几条），这里是最简单的透传。
 * 分类的增删改不在本类，而在 {@code TopicPostServiceImpl} 的
 * {@code saveType / updateType / deleteType}（管理端接口），
 * {@code CommentServiceImpl}、{@code TopicPostServiceImpl} 则直接用
 * {@code TopicTypeMapper} 查单个分类判断是否匿名。
 *
 * <p>注意返回的是数据库原序（没有显式 order by）。前端靠「全部」伪分类
 * （id=0，由 IndexView 插在最前）加真实分类拼出筛选 chips，
 * 如果要按展示顺序排序，需要在这里补 {@code orderByAsc}。
 *
 * <p>架构位置：Controller（ForumController#types）→ TopicService → 本类 → TopicTypeMapper。
 * 继承 MyBatis-Plus 的 {@code ServiceImpl} 拿到通用 CRUD，因此本类不用自己写 SQL，
 * 也不持有任何状态，是无状态单例，可安全地被并发调用。
 */
@Service
public class TopicServiceImpl extends ServiceImpl<TopicTypeMapper, TopicType> implements TopicService {

    /**
     * 取出全部帖子分类，供前端筛选 chips 与发帖下拉框使用。
     *
     * <p>分类量级很小（当前库里 13 条，含若干空分类），所以刻意不做分页、也不加 Redis 缓存：
     * 一次全表扫描的开销远小于维护缓存一致性的成本，代价是管理端改完分类后
     * 用户端要刷新一次页面才能看到新分类（列表接口 2 分钟缓存另算）。
     *
     * @return 全部分类实体列表，可能为空（空库）；每项含 code / name / color / anonymous，
     *         其中 anonymous=true 的分类在前端不展示作者
     */
    @Override
    public List<TopicType> listTypes() {
        // 透传给父类 list()：等价于无条件全表查询，不加 where 也不排序，由 MySQL 决定返回顺序
        return this.list();
    }
}
