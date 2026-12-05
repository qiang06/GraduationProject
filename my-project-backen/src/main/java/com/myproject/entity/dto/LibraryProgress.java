package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 在线阅读进度：一个用户对一本书只有一行，(uid, rid) 唯一。
 * page 是 PDF 页码，total_pages 用来算 percent，也方便列表显示「第 x / y 页」。
 *
 * <p>架构位置：属于「在线图书馆」站内阅读链路 —— 前端 LibraryReader 翻页后防抖调
 * {@code POST /api/campus/library/progress}，落到本表；列表页的「继续阅读」卡片再读回来。
 * 它不参与 EPUB／PDF 的实际解析，只记录「读到哪儿」，所以换了解析库也不影响数据。
 *
 * <p>关键设计与坑：① 该表靠唯一索引 + {@code INSERT ... ON DUPLICATE KEY UPDATE} 做 upsert，
 * 不能改成「先查再插」，快速连续翻页时两个请求会同时判定「不存在」而撞唯一键；<br>
 * ② {@code percent} 由服务端算好落库，前端只读，避免前后端算法不一致导致列表和阅读器上的百分比打架；<br>
 * ③ {@code page} 的语义随文件类型变化（PDF 页码 / EPUB locations 索引），前端必须按 {@code fileType} 解释，
 * 不能把它当纸书页码；<br>
 * ④ 不实现 {@link com.myproject.entity.BaseData}，因为它不直接作为接口出参（进度是嵌在资源详情里返回的）。
 */
@Data
@TableName("db_library_progress")
public class LibraryProgress {
    /** 主键，自增 */
    // 库里主键，业务上并不使用；真正的业务键是 (uid, rid) 这对唯一索引
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 用户 id */
    // 服务端从登录态取，保证只能读写自己的进度；换号登录不会串进度
    Integer uid;
    /** 资源 id（{@code db_library_resource.id}） */
    // 与 uid 组成唯一键；资源被删除时该行也要一起清，否则「继续阅读」会指向不存在的书
    Integer rid;
    /** 当前进度位置：PDF 是页码；EPUB 是 epub.js 的 locations 位置索引 */
    // 存「位置」而不是「百分比」，这样重算总页数（如改变字号导致重新分页）时还能回到原处
    Integer page;
    /** 总页数/总位置数，用于算百分比 */
    // 每次保存都会被前端回传的最新值覆盖：字号变化会改变 EPUB 的 locations 总数，不能只记第一次
    @TableField("total_pages")
    Integer totalPages;
    /** 阅读百分比 0~100，由服务端按 page/totalPages 计算后落库，前端只读 */
    // 服务端算的原因：totalPages 可能是 0 或 null（文件还没解析完），只有服务端能安全兜底避免除零
    Integer percent;
    /** 最近一次保存时间，列表「继续阅读」按此排序 */
    // 用户可能同时读多本书，靠它取「最新一本」；服务端写入，不受客户端时钟影响
    @TableField("update_time")
    Date updateTime;
}
