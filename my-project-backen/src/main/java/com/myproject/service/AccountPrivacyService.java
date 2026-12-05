package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.AccountPrivacy;
import com.myproject.entity.vo.request.PrivacySaveVO;

/**
 * 资料隐私开关的业务接口。
 *
 * <p>每个布尔字段代表「是否公开」，{@code false} 表示隐藏；
 * 前端「安全设置」页面逐项切换，提交时只带一个 {@code type} + {@code value}。
 *
 * <p>为什么一次只提交一项：隐私页是若干个独立开关，逐项提交可以让失败只影响那一项，
 * 也避免「整表单覆盖」把并发打开的两个标签页互相冲掉。代价是 Service 里要做
 * type 到实体字段的映射，新增开关必须同时改这里和 {@code PrivacySaveVO} 的校验。
 *
 * <p>另一个容易忽略的点：{@code false} 意味着隐藏，但<b>缺行</b>要按「全部公开」处理 ——
 * 读不到配置时不能当成全部隐藏，否则老账号会突然看不到任何联系方式。
 * 实现见 {@link com.myproject.service.impl.AccountPrivacyServiceImpl}。
 */
public interface AccountPrivacyService extends IService<AccountPrivacy> {

    /**
     * 修改单个隐私项（前端一次只提交一项）。
     *
     * <p>行不存在时先补一行默认值再改，所以调用方不必先调 {@link #accountPrivacy} 检查。
     *
     * @param id 账号 uid
     * @param vo {@code type} 为隐私项名（phone / email / gender / wx / qq），
     *           {@code status} 为是否公开
     * @throws IllegalArgumentException type 为空或不支持时抛出，由全局异常处理器转成 400
     *         （早期不判空会直接 NPE 变 500，已修）
     */
    void savePrivacy(int id, PrivacySaveVO vo);

    /**
     * 读取某个账号的隐私配置。
     *
     * <p>没有记录时不会返回 {@code null}，而是返回一个全部默认值的对象，
     * 调用方不必再判空。
     *
     * @param id 账号 uid
     * @return 隐私对象（缺记录时为默认值，即全部公开）
     */
    AccountPrivacy accountPrivacy(int id);
}
