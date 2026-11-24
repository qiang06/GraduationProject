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
 */
@Service
public class NotificationServiceImpl implements NotificationService {
    @Resource NotificationMapper mapper;

    /**
     * 写一条未读通知（{@code is_read=0}，时间取服务端 {@code new Date()}）。
     *
     * @param url 点击通知要跳转的站内地址，可为 {@code null}（系统通知没有跳转目标）
     */
    @Override
    public void create(int uid, String title, String content, String type, String url) {
        mapper.insert(new Notification(null, uid, title, content, type, url, new Date(), 0));
    }

    /**
     * 分页列出自己的通知，按时间倒序。
     *
     * <p>{@code asViewObject} 只能拷同名字段，而 VO 里字段叫 {@code read}，
     * 所以必须手动 {@code setRead} 补一次。
     */
    @Override
    public PageVO<NotificationVO> list(int uid, int page, int size) {
        Page<Notification> result = mapper.selectPage(new Page<>(page, size), new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUid, uid).orderByDesc(Notification::getTime));
        List<NotificationVO> items = result.getRecords().stream().map(n -> {
            NotificationVO vo = n.asViewObject(NotificationVO.class);
            // 实体字段叫 isRead（避开 MySQL 保留字 read），前端仍用 read
            vo.setRead(n.getIsRead());
            return vo;
        }).toList();
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 未读数：铃铛红点用，只数 {@code is_read=0} */
    @Override public long unreadCount(int uid) {
        return mapper.selectCount(new LambdaQueryWrapper<Notification>().eq(Notification::getUid, uid).eq(Notification::getIsRead, 0));
    }

    /**
     * 标记单条已读。
     *
     * <p>条件里带 {@code uid}，所以别人的通知 id 传进来也改不动（返回 {@code false}）；
     * 已经读过的再调一次影响 0 行，同样返回 {@code false}，但不算错误。
     */
    @Override public boolean markRead(int uid, int id) {
        return mapper.update(null, new LambdaUpdateWrapper<Notification>().eq(Notification::getId, id).eq(Notification::getUid, uid).eq(Notification::getIsRead, 0).set(Notification::getIsRead, 1)) > 0;
    }

    /** 一键全部已读，返回实际更新行数（只影响自己的未读） */
    @Override public int markAllRead(int uid) {
        return mapper.update(null, new LambdaUpdateWrapper<Notification>().eq(Notification::getUid, uid).eq(Notification::getIsRead, 0).set(Notification::getIsRead, 1));
    }
}
