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
 */
@Service
public class TopicServiceImpl extends ServiceImpl<TopicTypeMapper, TopicType> implements TopicService {

    @Override
    public List<TopicType> listTypes() {
        return this.list();
    }
}
