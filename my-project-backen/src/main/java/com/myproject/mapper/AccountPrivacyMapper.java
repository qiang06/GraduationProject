package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.AccountPrivacy;
import org.apache.ibatis.annotations.Mapper;

/**
 * 隐私开关表 {@code db_account_privacy} 的数据访问层。
 *
 * <p>每行一个账号，用 {@link BaseMapper} 的 insert/updateById 即可；
 * 「隐藏了哪些字段」的推导在 {@code AccountPrivacy.hiddenFields()} 里做。
 */
@Mapper
public interface AccountPrivacyMapper extends BaseMapper<AccountPrivacy> {

}
