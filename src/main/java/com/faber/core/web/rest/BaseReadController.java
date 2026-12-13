package com.faber.core.web.rest;

import com.faber.core.annotation.FaLogOpr;
import com.faber.core.annotation.LogNoRet;
import com.faber.core.constant.CommonConstants;
import com.faber.core.enums.LogCrudEnum;
import com.faber.core.web.biz.BaseBiz;
import com.faber.core.vo.msg.Ret;
import com.faber.core.vo.msg.TableRet;
import com.faber.core.vo.utils.SelectOption;
import com.faber.core.utils.BaseResHandler;
import com.faber.core.vo.query.QueryParams;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.io.Serializable;
import java.util.List;

/**
 * <h3>通用只读 REST 接口父类</h3>
 *
 * <table>
 *     <thead><tr><td>方法</td><td>说明</td></tr></thead>
 *     <tbody>
 *         <tr><td>{@link BaseReadController#getById}</td>           <td>根据 ID 查询记录</td></tr>
 *         <tr><td>{@link BaseReadController#getDetail}</td>         <td>根据 ID 查询详情</td></tr>
 *         <tr><td>{@link BaseReadController#getByIds}</td>          <td>根据 ID 集合批量查询</td></tr>
 *         <tr><td>{@link BaseReadController#all}</td>               <td>查询列表（受单次返回上限约束）</td></tr>
 *         <tr><td>{@link BaseReadController#list}</td>              <td>按条件查询列表</td></tr>
 *         <tr><td>{@link BaseReadController#listN}</td>             <td>按条件查询前 N 条记录</td></tr>
 *         <tr><td>{@link BaseReadController#options}</td>           <td>查询已声明显示字段的下拉选项</td></tr>
 *         <tr><td>{@link BaseReadController#mineList}</td>          <td>按条件查询当前用户创建的记录</td></tr>
 *         <tr><td>{@link BaseReadController#count}</td>             <td>统计符合条件的记录数</td></tr>
 *         <tr><td>{@link BaseReadController#mineCount}</td>         <td>统计当前用户创建的记录数</td></tr>
 *         <tr><td>{@link BaseReadController#exists}</td>            <td>判断是否存在匹配记录</td></tr>
 *         <tr><td>{@link BaseReadController#page}</td>              <td>按条件分页查询</td></tr>
 *         <tr><td>{@link BaseReadController#minePage}</td>          <td>分页查询当前用户创建的记录</td></tr>
 *     </tbody>
 * </table>
 *
 * <p>列表和分页查询最多返回 {@link CommonConstants#QUERY_MAX_COUNT} 条，统计总数不截断。</p>
 * <p>仅 {@link #mineList}、{@link #minePage} 和 {@link #mineCount} 自动限定创建人，其他查询的数据范围由业务层控制。</p>
 *
 * @param <Biz>    业务类，继承 {@link BaseBiz}
 * @param <Entity> 实体类型
 * @param <Key>    主键类型
 */
public abstract class BaseReadController<Biz extends BaseBiz<?, Entity>, Entity, Key extends Serializable> extends BaseResHandler {

    @Autowired
    protected Biz baseBiz;

    private List<Entity> limitRows(List<Entity> rows) {
        if (rows.size() <= CommonConstants.QUERY_MAX_COUNT) {
            return rows;
        }
        return rows.subList(0, (int) CommonConstants.QUERY_MAX_COUNT);
    }

    @FaLogOpr(value = "id查询", crud = LogCrudEnum.R)
    @RequestMapping(value = "/getById/{id}", method = RequestMethod.GET)
    @ResponseBody
    public Ret<Entity> getById(@PathVariable Key id) {
        Entity o = baseBiz.getById(id);
        return ok(o);
    }

    @FaLogOpr(value = "查询详情", crud = LogCrudEnum.R)
    @RequestMapping(value = "/getDetail/{id}", method = RequestMethod.GET)
    @ResponseBody
    public Ret<Entity> getDetail(@PathVariable Key id) {
        Entity o = baseBiz.getDetailById(id);
        return ok(o);
    }

    @FaLogOpr(value = "批量查询", crud = LogCrudEnum.R)
    @RequestMapping(value = "/getByIds", method = RequestMethod.POST)
    @ResponseBody
    public Ret<List<Entity>> getByIds(@RequestBody List<Key> ids) {
        List<Entity> o = baseBiz.getByIds(ids);
        return ok(limitRows(o));
    }

    @FaLogOpr(value = "全部获取", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/all", method = RequestMethod.GET)
    @ResponseBody
    public Ret<List<Entity>> all() {
        List<Entity> list = baseBiz.list();
        return ok(limitRows(list));
    }

    @FaLogOpr(value = "列表获取", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/list", method = RequestMethod.POST)
    @ResponseBody
    public Ret<List<Entity>> list(@RequestBody QueryParams query) {
        query.setLimitList(true);
        List<Entity> list = baseBiz.list(query);
        return ok(limitRows(list));
    }

    @FaLogOpr(value = "列表获取", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/listN", method = RequestMethod.POST)
    @ResponseBody
    public Ret<List<Entity>> listN(@RequestParam("topN") Integer topN, @RequestBody QueryParams query) {
        List<Entity> list = baseBiz.listN(query, topN);
        return ok(limitRows(list));
    }

    @FaLogOpr(value = "下拉选项", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/options", method = RequestMethod.POST)
    @ResponseBody
    public Ret<List<SelectOption>> options(@RequestBody QueryParams query) {
        return ok(baseBiz.options(query));
    }

    @FaLogOpr(value = "个人列表", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/mineList", method = RequestMethod.POST)
    @ResponseBody
    public Ret<List<Entity>> mineList(@RequestBody QueryParams query) {
        query.setLimitList(true);
        List<Entity> list = baseBiz.mineList(query);
        return ok(limitRows(list));
    }

    @FaLogOpr(value = "计数", crud = LogCrudEnum.R)
    @RequestMapping(value = "/count", method = RequestMethod.POST)
    @ResponseBody
    public Ret<Long> count(@RequestBody QueryParams query) {
        return ok(baseBiz.countByQuery(query));
    }

    @FaLogOpr(value = "个人计数", crud = LogCrudEnum.R)
    @RequestMapping(value = "/mineCount", method = RequestMethod.POST)
    @ResponseBody
    public Ret<Long> mineCount(@RequestBody QueryParams query) {
        return ok(baseBiz.mineCount(query));
    }

    @FaLogOpr(value = "存在性查询", crud = LogCrudEnum.R)
    @RequestMapping(value = "/exists", method = RequestMethod.POST)
    @ResponseBody
    public Ret<Boolean> exists(@RequestBody QueryParams query) {
        return ok(baseBiz.existsByQuery(query));
    }

    @FaLogOpr(value = "分页查询", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/page", method = RequestMethod.POST)
    @ResponseBody
    public TableRet<Entity> page(@RequestBody QueryParams query) {
        query.setPageSize(BaseBiz.limitQuerySize(query.getPageSize()));
        return baseBiz.selectPageByQuery(query);
    }

    @FaLogOpr(value = "个人分页查询", crud = LogCrudEnum.R)
    @LogNoRet
    @RequestMapping(value = "/minePage", method = RequestMethod.POST)
    @ResponseBody
    public TableRet<Entity> minePage(@RequestBody QueryParams query) {
        return baseBiz.minePage(query);
    }
}
