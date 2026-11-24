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
 */
@Data
@TableName("db_image_store")
@AllArgsConstructor
public class StoreImage {
    /** 上传者账号 id */
    Integer uid;
    /** 对象名（MinIO 相对路径，如 {@code /cache/20261024/<uuid>}） */
    String name;
    /** 上传时间 */
    Date time;
}
