package com.myproject.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.AccountPrivacy;
import com.myproject.entity.vo.request.PrivacySaveVO;
import com.myproject.mapper.AccountPrivacyMapper;
import com.myproject.service.AccountPrivacyService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 隐私开关实现。
 * <p>
 * 一行存一个人的五个开关（phone/email/gender/wx/qq），默认全 {@code false}（不公开）。
 * 前端按「一次改一项」提交 {@code {type, status}}，所以这里是 switch 分发而不是整行覆盖；
 * 第一次修改时才真正插入，没改过的用户在表里没有记录，读取时用内存默认值兜底。
 */
@Service
public class AccountPrivacyServiceImpl extends ServiceImpl<AccountPrivacyMapper, AccountPrivacy> implements AccountPrivacyService {

    /** 改单个隐私开关：{@code type} 不区分大小写的话会有歧义，这里按小写精确匹配，未知项直接报错 */
    @Override
    @Transactional
    public void savePrivacy(int id, PrivacySaveVO vo) {
        AccountPrivacy privacy = Optional.ofNullable(this.getById(id)).orElse(new AccountPrivacy(id));
        boolean status = vo.isStatus();
        String type = vo.getType();
        // 前端按「一项一次」提交 {type,status}；type 缺失时以前会 NPE 变成 500
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("隐私项不能为空");
        }
        switch (type) {
            case "phone" -> privacy.setPhone(status);
            case "email", "emial" -> privacy.setEmail(status);
            case "gender" -> privacy.setGender(status);
            case "wx" -> privacy.setWx(status);
            case "qq" -> privacy.setQq(status);
            default -> throw new IllegalArgumentException("不支持的隐私项：" + type);
        }
        this.saveOrUpdate(privacy);
    }

    /** 读隐私设置：没有记录时返回全 false 的默认对象，调用方不用判空 */
    public AccountPrivacy accountPrivacy(int id) {
        //不去改状态就不去查数据库一直用默认值
        return Optional.ofNullable(this.getById(id)).orElse(new AccountPrivacy(id));
    }
}
