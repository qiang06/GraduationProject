package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.AccountPrivacy;
import com.myproject.entity.vo.request.PrivacySaveVO;

/**
 * 资料隐私开关的业务接口。
 *
 * <p>每个布尔字段代表「是否公开」，{@code false} 表示隐藏；
 * 前端「安全设置」页面逐项切换，提交时只带一个 {@code type} + {@code value}。
 */
public interface AccountPrivacyService extends IService<AccountPrivacy> {

    /**
     * 修改单个隐私项（前端一次只提交一项）。
     *
     * @param id 账号 uid
     * @param vo {@code type} 为隐私项名（phone / email / gender / wx / qq），
     *           {@code status} 为是否公开
     * @throws IllegalArgumentException type 为空或不支持时抛出，由全局异常处理器转成 400
     */
    void savePrivacy(int id, PrivacySaveVO vo);

    /**
     * 读取某个账号的隐私配置。
     *
     * <p>没有记录时不会返回 {@code null}，而是返回一个全部默认值的对象，
     * 调用方不必再判空。
     *
     * @param id 账号 uid
     * @return 隐私对象（缺记录时为默认值）
     */
    AccountPrivacy accountPrivacy(int id);
}
