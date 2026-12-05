package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.myproject.entity.dto.Notification;
import com.myproject.entity.vo.response.NotificationVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.mapper.NotificationMapper;
import com.myproject.service.NotificationService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

/**
 * 站内消息实现：写入（发通知）+ 读取（列表/未读数）+ 标记已读。
 *
 * <p>通知是「写扩散」的：评论、回复、点赞、收藏、管理端操作发生时各自调 {@link #create}，
 * 直接往 {@code db_notification} 插一行，读的时候只按 {@code uid} 查，不联表。
 *
 * <p>两个坑要留意：实体字段必须叫 {@code isRead}（否则 MyBatis-Plus 生成
 * {@code is_read AS read}，而 {@code READ} 是 MySQL 保留字，消息列表直接 500，见坑 18）；
 * 所有读写都以 {@code uid} 为条件，天然不会串号。
 *
 * <p>设计取舍：本类没有继承 {@code ServiceImpl}，只用 {@code mapper} 直连，
 * 因为消息表只做简单的增/查/改，不需要 IService 提供的一批通用方法；
 * 另外写扩散意味着「发通知」不能失败影响主流程，所以 {@code create} 不返回值、不抛业务异常，
 * 调用方（评论/点赞/管理端 Service）也就不必判断结果。
 */
@Service
public class NotificationServiceImpl implements NotificationService {
    /** MyBatis-Plus 的 Mapper 代理：消息表所有 SQL 都由它发出，本类不写 XML */
    @Resource NotificationMapper mapper;

    /**
     * 写一条未读通知（{@code is_read=0}，时间取服务端 {@code new Date()}）。
     *
     * <p>发起者与接收者相同（自己评论自己的帖子）由调用方过滤，这里不做判重：
     * 同一个人短时间内多次点赞/取消会产生多条记录，属产品预期的「流水」而非缺陷。
     *
     * @param uid     接收者账号 id，必须是通知的最终落点（如帖子的楼主）
     * @param title   通知标题，列表上第一行粗体显示，如「有人回复了你的帖子」
     * @param content 通知正文，一般是评论摘录，前端截断显示
     * @param type    通知类型（如 comment/like/system），前端据此选图标或跳转策略
     * @param url     点击通知要跳转的站内地址，可为 {@code null}（系统通知没有跳转目标）
     */
    @Override
    public void create(int uid, String title, String content, String type, String url) {
        // 直接 insert 整行：第一个参数是 id，传 null 让数据库自增；最后一个 0 就是「未读」
        mapper.insert(new Notification(null, uid, title, content, type, url, new Date(), 0));
    }

    /**
     * 分页列出自己的通知，按时间倒序。
     *
     * <p>{@code asViewObject} 只能拷同名字段，而 VO 里字段叫 {@code read}，
     * 所以必须手动 {@code setRead} 补一次。
     *
     * @param uid  当前登录用户 id，兼作越权防护：SQL 里固定拼 uid 条件
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 通知分页结果，[read] 字段已按实体 isRead 回填
     */
    @Override
    public PageVO<NotificationVO> list(int uid, int page, int size) {
        // 条件只有「自己的 + 按时间倒序」：消息没有分类/搜索，越简单越好，也让 uid 索引能直接用上
        Page<Notification> result = mapper.selectPage(new Page<>(page, size), new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUid, uid).orderByDesc(Notification::getTime));
        // 逐条转 VO：read 字段名不一致，必须手工补，否则前端红点判断永远失败
        List<NotificationVO> items = result.getRecords().stream().map(n -> {
            // 反射拷贝同名字段（id/uid/title/content/type/url/time）；read 与 isRead 名字不同，拷不过去
            NotificationVO vo = n.asViewObject(NotificationVO.class);
            // 实体字段叫 isRead（避开 MySQL 保留字 read），前端仍用 read
            vo.setRead(n.getIsRead());
            // 交回 map
            return vo;
        }).toList();
        // 统一分页结构，total/pages 直接来自 count 查询
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 未读数：铃铛红点用，只数 {@code is_read=0} */
    @Override public long unreadCount(int uid) {
        // count(*) 带两个条件：本人 + 未读；返回 long 是 MyBatis-Plus 的约定，前端按数字直接用
        return mapper.selectCount(new LambdaQueryWrapper<Notification>().eq(Notification::getUid, uid).eq(Notification::getIsRead, 0));
    }

    /**
     * 标记单条已读。
     *
     * <p>条件里带 {@code uid}，所以别人的通知 id 传进来也改不动（返回 {@code false}）；
     * 已经读过的再调一次影响 0 行，同样返回 {@code false}，但不算错误。
     *
     * @param uid 当前登录用户 id，用于防止改别人的消息
     * @param id  通知主键
     * @return 是否真的把一条未读改成了已读
     */
    @Override public boolean markRead(int uid, int id) {
        // 一条 UPDATE ... SET is_read=1 WHERE id=? AND uid=? AND is_read=0；影响行数 > 0 即成功
        return mapper.update(null, new LambdaUpdateWrapper<Notification>().eq(Notification::getId, id).eq(Notification::getUid, uid).eq(Notification::getIsRead, 0).set(Notification::getIsRead, 1)) > 0;
    }

    /** 一键全部已读，返回实际更新行数（只影响自己的未读） */
    @Override public int markAllRead(int uid) {
        // WHERE uid=? AND is_read=0 一条批量 UPDATE：重复点击时第二次影响 0 行，天然幂等
        return mapper.update(null, new LambdaUpdateWrapper<Notification>().eq(Notification::getUid, uid).eq(Notification::getIsRead, 0).set(Notification::getIsRead, 1));
    }
}
