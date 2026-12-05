package com.myproject.service.impl;

// MyBatis-Plus 的 ServiceImpl：直接白拿 getById / saveOrUpdate，本类没有自定义 SQL
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.AccountPrivacy;
import com.myproject.entity.vo.request.PrivacySaveVO;
// 持久层与服务接口：Mapper 由 MyBatis-Plus 按泛型自动生成，接口只是本类的对外契约
import com.myproject.mapper.AccountPrivacyMapper;
import com.myproject.service.AccountPrivacyService;
// 容器与事务：@Service 交给 Spring 托管，@Transactional 声明写方法的原子性
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Optional 用来把「查不到」压成一行 orElse，省掉显式判空分支
import java.util.Optional;

/**
 * 隐私开关实现。
 * <p>
 * 一行存一个人的五个开关（phone/email/gender/wx/qq），默认全 {@code false}（不公开）。
 * 前端按「一次改一项」提交 {@code {type, status}}，所以这里是 switch 分发而不是整行覆盖；
 * 第一次修改时才真正插入，没改过的用户在表里没有记录，读取时用内存默认值兜底。
 */
@Service
// 五个开关存在同一行（主键就是 uid），所以不需要自定义 SQL 与关联查询
public class AccountPrivacyServiceImpl extends ServiceImpl<AccountPrivacyMapper, AccountPrivacy> implements AccountPrivacyService {

    /**
     * 改单个隐私开关：按 {@code type} 分发到对应布尔字段，未知项直接报错，不做静默兼容
     *
     * <p>先取现有一行（没有就现造），只改命中的那个字段，其余字段原样带回去 —— 因为前端一次只改一项，
     * 若整行覆盖会把其它开关一起写成默认值。{@code "emial"} 是前端历史拼写的兼容分支。</p>
     *
     * @param id  账号 uid，等于 {@code db_account_privacy} 主键
     * @param vo  前端提交的 {@code {type, status}}，{@code type} 为空或未知时抛异常
     * @throws IllegalArgumentException {@code type} 为空/空白，或不在 phone|email|emial|gender|wx|qq 之内
     */
    @Override
    @Transactional  // 这一行只是语义声明：单表 saveOrUpdate 本身已是原子操作，留着是为了写方法与读方法一眼可分
    public void savePrivacy(int id, PrivacySaveVO vo) {
        // 先取现有行；没有行就拿 uid 现造一个（五个开关默认 false = 全部隐藏），避免为「首次修改」写两条分支
        AccountPrivacy privacy = Optional.ofNullable(this.getById(id)).orElse(new AccountPrivacy(id));
        // 要写入的开关值：true = 公开该项，false = 隐藏
        boolean status = vo.isStatus();
        // 要改的项名，由前端给出，与实体字段名一一对应
        String type = vo.getType();
        // 前端按「一项一次」提交 {type,status}；type 缺失时以前会 NPE 变成 500
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("隐私项不能为空");
        }
        // 每个分支只改一个字段、其余字段沿用库里的旧值，所以不能整行 new 出来覆盖
        switch (type) {
            case "phone" -> privacy.setPhone(status);
            case "email", "emial" -> privacy.setEmail(status);  // 兼容前端历史拼写 emial，老页面提交的不能失效
            case "gender" -> privacy.setGender(status);
            // 微信与 QQ 是两个独立开关，互不影响
            case "wx" -> privacy.setWx(status);
            case "qq" -> privacy.setQq(status);
            default -> throw new IllegalArgumentException("不支持的隐私项：" + type);  // 全局异常处理器转 400，不静默忽略
        }
        // saveOrUpdate 按主键判存在：第一次改开关时插入行，之后都是更新
        this.saveOrUpdate(privacy);
    }

    /**
     * 读隐私设置：没有记录时返回全 false 的默认对象，调用方不用判空
     *
     * <p>「查不到」是一条正常状态，不是异常：{@code db_account_privacy} 只在该用户第一次改开关时才插入行，
     * 所以绝大多数账号在这里都没有记录。返回的 {@code new AccountPrivacy(id)} 五个开关默认 {@code false}
     * （即全部不公开），与「注册后联系方式默认隐藏」的产品约定一致；构造只需 uid，不存在空指针。
     *
     * <p>注意这个方法没有 {@code @Override}，但确实是 {@code AccountPrivacyService} 接口的实现
     * （接口那份给 {@code UserController} 与帖子详情用）。读路径不加缓存：用户改完开关要立刻在详情页生效，
     * 多查一次主键比再维护一套缓存失效逻辑省事。
     *
     * @param id 账号 uid，也是 {@code db_account_privacy} 的主键
     * @return 隐私设置；该账号从未修改过时返回全 false 的默认对象，不是 {@code null}
     */
    public AccountPrivacy accountPrivacy(int id) {
        //不去改状态就不去查数据库一直用默认值
        // 补充：这里其实仍会按主键查一次，只是查不到时回落成默认对象 —— 调用方只需关心「一定拿到可用对象」
        return Optional.ofNullable(this.getById(id)).orElse(new AccountPrivacy(id));
    }
}
