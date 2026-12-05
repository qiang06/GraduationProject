package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.Date;

/**
 * 图片元数据表 {@code db_image_store}，只记录「谁在什么时候传了什么」。
 *
 * <p>图片本体存在 MinIO，这张表没有主键、也不参与业务查询，
 * 目前仅用于上传留痕（限流与归属都靠 Controller 里的 uid 判断）。
 *
 * <p>架构位置：ImageServiceImpl 在对象落 MinIO 之后插一行；读取路径完全绕过它 ——
 * 帖子／评论正文里存的是 MinIO 相对路径，展示时由 {@code /images/**} 直接回源，
 * 所以这张表不承担「引用计数」或「级联删除」的职责。
 *
 * <p>关键设计与坑：① 没有 {@code @TableId}，因为表里没建主键列，MyBatis-Plus 只按全字段 insert，
 * 若要按条件更新／删除请别指望它；<br>
 * ② 字段名与列名一一对应（uid / name / time），不需要 @TableField；<br>
 * ③ 不实现 {@link BaseData}：它没有出参 VO，也不做反射拷贝；<br>
 * ④ 删掉一张图片不会删这一行，同理删行也不删 MinIO 对象 —— 目前接受这种「留痕」语义，
 * 若将来要做垃圾回收，得改成以对象存储为准的反向扫描。
 */
@Data
@TableName("db_image_store")
@AllArgsConstructor
public class StoreImage {
    /** 上传者账号 id */
    // 从登录态取，用于事后追溯「这张图是谁传的」；不影响图片访问权限（图片路径本身不可猜）
    Integer uid;
    /** 对象名（MinIO 相对路径，如 {@code /cache/20261024/<uuid>}） */
    // 存相对路径而非完整 URL：换域名／换端口时不用回填数据，前端拼 baseURL 即可
    String name;
    /** 上传时间 */
    // 服务端写入；按日期分目录（/cache/yyyyMMdd/）就是靠它，便于运维按天清理
    Date time;
}
