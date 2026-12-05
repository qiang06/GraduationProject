package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.AccountPrivacy;
import org.apache.ibatis.annotations.Mapper;

/**
 * 隐私开关表 {@code db_account_privacy} 的数据访问层。
 *
 * <p>每行一个账号，用 {@link BaseMapper} 的 insert/updateById 即可；
 * 「隐藏了哪些字段」的推导在 {@code AccountPrivacy.hiddenFields()} 里做。
 *
 * <p>调用方：{@code AccountPrivacyServiceImpl} 的 {@code accountPrivacy}（查）与
 * {@code savePrivacy}（改单项）；用户没有访问过安全设置页时库里可能<b>没有</b>这一行，
 * 所以读取要在 Service 里兜底成「全部公开」的默认对象，而不是让这里返回 null 往上抛。
 *
 * <p>语义提醒：字段名是「是否公开」，{@code false} 表示隐藏 —— 新加开关时别把真假写反。
 */
@Mapper
public interface AccountPrivacyMapper extends BaseMapper<AccountPrivacy> {

}
