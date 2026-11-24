package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.AccountDetails;
import com.myproject.entity.vo.request.DetailsSaveVO;

/**
 * 账号资料（性别／手机／QQ／微信／简介）的业务接口。
 *
 * <p>资料行与账号行共用 uid 作主键，注册时由认证模块一并插入，
 * 这里负责读出来和按 VO 覆盖保存。
 */
public interface AccountDetailsService extends IService<AccountDetails> {

    /**
     * 按账号 id 查资料行。
     *
     * @param id 账号 uid
     * @return 资料对象；没有记录时返回 {@code null}（前端按「未填写」处理）
     */
    AccountDetails findAccountDetailsById(int id);

    /**
     * 保存资料：按 uid 先查后更新（不存在则插入）。
     *
     * @param id 账号 uid
     * @param vo 前端提交的资料，用户名也在其中（会同时更新 {@code db_account.username}）
     * @return 是否保存成功
     */
    boolean saveAccountDetails(int id, DetailsSaveVO vo);
}
