package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.AccountDetails;
import com.myproject.entity.vo.request.DetailsSaveVO;

/**
 * 账号资料（性别／手机／QQ／微信／简介）的业务接口。
 *
 * <p>资料行与账号行共用 uid 作主键，注册时由认证模块一并插入，
 * 这里负责读出来和按 VO 覆盖保存。
 *
 * <p>职责边界：本接口只管<b>真实值</b>的读写，「某个字段对外是否可见」由
 * {@link AccountPrivacyService} 决定，过滤发生在组装帖子详情/作者面板的阶段。
 * 所以这里读出来的资料不能直接丢给陌生人看。
 *
 * <p>另一个跨表的地方：{@code saveAccountDetails} 会顺手更新
 * {@code db_account.username}（资料页允许改用户名），失败时两张表必须一起回滚，
 * 否则会出现「资料改了、登录名没改」的半截状态。实现见
 * {@link com.myproject.service.impl.AccountDetailsServiceImpl}。
 */
public interface AccountDetailsService extends IService<AccountDetails> {

    /**
     * 按账号 id 查资料行。
     *
     * <p>注册流程理论上保证了每人都有一行，但历史数据/手工插账号可能缺行，
     * 所以返回 {@code null} 是合法情况，调用方要能兜住。
     *
     * @param id 账号 uid
     * @return 资料对象；没有记录时返回 {@code null}（前端按「未填写」处理）
     */
    AccountDetails findAccountDetailsById(int id);

    /**
     * 保存资料：按 uid 先查后更新（不存在则插入）。
     *
     * <p>「先查后写」在这里是必要的：uid 是主键，直接 insert 在上限场景会撞主键，
     * 而 {@code updateById} 对不存在的行又什么都不做，两种写法都不够。
     *
     * <p>注意 {@code vo.username} 是必填的（早期缺失过 {@code @NotBlank}，
     * 不传会执行 {@code UPDATE username = NULL}，把账号登录名抹掉，属于数据破坏性缺陷），
     * 校验放在 VO 上，这里再信任它。
     *
     * @param id 账号 uid
     * @param vo 前端提交的资料，用户名也在其中（会同时更新 {@code db_account.username}）
     * @return 是否保存成功
     */
    boolean saveAccountDetails(int id, DetailsSaveVO vo);
}
