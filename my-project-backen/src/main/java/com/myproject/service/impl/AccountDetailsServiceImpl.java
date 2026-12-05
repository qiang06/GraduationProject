package com.myproject.service.impl;

// MyBatis-Plus 的 ServiceImpl：直接白拿 getById / saveOrUpdate / update 等方法，本类没有自定义 SQL
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.AccountDetails;
import com.myproject.entity.vo.request.DetailsSaveVO;
// 持久层与两个服务：Mapper 由 MyBatis-Plus 按泛型自动实现；AccountService 只为「改名」跨服务调用
import com.myproject.mapper.AccountDetailsMapper;
import com.myproject.service.AccountDetailsService;
import com.myproject.service.AccountService;
// 容器与事务：@Resource 注入依赖，@Transactional 让两张表的写入共进退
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
    AccountService accountService;  // 只为改名这一件事注入：username 存在 db_account，不在本表

    /**
     * 按 uid 查详细资料，没有记录时返回 {@code null}（调用方用空对象兜底）。
     *
     * <p>表主键就是 uid，所以「查不到」只有一种含义：这个人从没保存过资料。
     * 这里故意不兜底成空对象，让调用方能区分「没填过」和「填了空字符串」；
     * 帖子详情、管理端用户列表这些调用方自己决定显示什么占位文案。
     *
     * @param id 账号 uid（即 db_account_details 主键）
     * @return 详细资料；该账号没有资料行时返回 {@code null}，不是抛异常
     */
    @Override
    public AccountDetails findAccountDetailsById(int id) {

        // 单主键查询，走 ServiceImpl 自带实现即可，不需要自定义 SQL
        return this.getById(id);
    }

    /**
     * 保存资料（含改名）。
     *
     * <p>重名校验的写法是「按用户名查一次：查不到，或者查到的是自己」才算通过 ——
     * 后者不能省，否则用户不改名直接点保存会被自己挡住。
     *
     * <p>两张表在同一个事务里改：先 {@code db_account.username}，再 {@code db_account_details}。
     * 失败模式是想过的——用户名改成功、资料写失败会留下「名字变了但资料还是旧的」，
     * 所以用 {@code @Transactional} 把两步绑在一起，任一失败整体回滚。
     * <b>不校验</b> {@code vo} 里的字段格式：长度/非空由 {@code DetailsSaveVO} 上的
     * {@code @NotBlank} 等注解在 Controller 层挡掉，进了这一层就认为参数合法。
     *
     * @param id 当前登录用户 uid，同时是 {@code db_account_details} 的主键
     * @param vo 资料表单；{@code username} 会被写回 {@code db_account}
     * @return {@code true} 保存成功；{@code false} 表示用户名被别的账号占用，Controller 会回 400
     */
    @Override
    @Transactional
    public boolean saveAccountDetails(int id, DetailsSaveVO vo) {
        // 一次查询办两件事：确认用户名是否被占用，并拿到占用者 id 判断「是不是自己」
        Account account = accountService.findAccountByNameOrEmail(vo.getUsername());
        // 查不到说明名字空着；查到且 id 相同说明用户没改名，两种情况都放行
        if (account == null || account.getId() == id) {
            // 用户名先落到 db_account（那里的 uk_username 才是重名的最终裁判）
            accountService.update()
                    .eq("id",id)  // 只改自己这一行，别把别人名字覆盖掉
                    .set("username",vo.getUsername())
                    .update();

            // AccountDetails(id) 用 uid 当主键构造，等价于 upsert 一行
            this.saveOrUpdate(new AccountDetails(
                    id,vo.getGender(),vo.getPhone(),  // 构造参数顺序：uid、性别、手机
                    vo.getQq(),vo.getWx(),vo.getDesc()  // 再是 QQ、微信、简介，与实体字段一一对应
            ));
            return true;  // 两张表都写完才算成功
        }
        // 走到这里说明用户名已被别的账号占用：本次一张表都不改，交给 Controller 回 400
        return false;
    }
}
