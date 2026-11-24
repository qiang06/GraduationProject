package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.TopicType;

import java.util.List;

/**
 * 帖子分类的业务接口（{@code db_topic_type}）。
 *
 * <p>分类数量少、几乎不变，读出来的列表会进 Redis 缓存，
 * 发帖下拉框、列表筛选 chips、{@code TopicTag} 配色都依赖它。
 * 注意分类的 {@code code} 创建后不可修改，且分类下还有帖子时不允许删除。
 */
public interface TopicService extends IService<TopicType> {

    /**
     * 取全部分类（带缓存）。
     *
     * @return 分类列表，包含前端用的 name/code/color/anonymous 等字段
     */
    List<TopicType> listTypes();
}
