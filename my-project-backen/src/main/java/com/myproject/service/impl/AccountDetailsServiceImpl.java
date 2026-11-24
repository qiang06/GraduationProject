package com.myproject.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.AccountDetails;
import com.myproject.entity.vo.request.DetailsSaveVO;
import com.myproject.mapper.AccountDetailsMapper;
import com.myproject.service.AccountDetailsService;
import com.myproject.service.AccountService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账号详细资料实现。
 *
 * <p>{@code db_account_details} 的主键就是账号 uid（与 {@code db_account} 一对一），
 * 所以保存时用 {@code saveOrUpdate}：没有行就插、有行就按 id 更新。
 *
 * <p>用户名不在 {@code db_account_details} 里，而在 {@code db_account.username}，
 * 因此保存资料需要在**同一个事务**里更新两张表：先查重名，再改用户名，再写详细资料。
 */
@Service
public class AccountDetailsServiceImpl extends ServiceImpl<AccountDetailsMapper, AccountDetails> implements AccountDetailsService {


    @Resource
    AccountService accountService;

    /**
     * 按 uid 查详细资料，没有记录时返回 {@code null}（调用方用空对象兜底）。
     */
    @Override
    public AccountDetails findAccountDetailsById(int id) {

        return this.getById(id);
    }

    /**
     * 保存资料（含改名）。
     *
     * <p>重名校验的写法是「按用户名查一次：查不到，或者查到的是自己」才算通过 ——
     * 后者不能省，否则用户不改名直接点保存会被自己挡住。
     *
     * @return {@code false} 表示用户名被别的账号占用，Controller 会回 400
     */
    @Override
    @Transactional
    public boolean saveAccountDetails(int id, DetailsSaveVO vo) {
        Account account = accountService.findAccountByNameOrEmail(vo.getUsername());
        if (account == null || account.getId() == id) {
            accountService.update()
                    .eq("id",id)
                    .set("username",vo.getUsername())
                    .update();

            // AccountDetails(id) 用 uid 当主键构造，等价于 upsert 一行
            this.saveOrUpdate(new AccountDetails(
                    id,vo.getGender(),vo.getPhone(),
                    vo.getQq(),vo.getWx(),vo.getDesc()
            ));
            return true;
        }
        return false;
    }
}
