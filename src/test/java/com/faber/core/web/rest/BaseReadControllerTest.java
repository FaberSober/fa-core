package com.faber.core.web.rest;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.faber.core.annotation.FaOptionLabel;
import com.faber.core.config.mybatis.base.FaBaseMapper;
import com.faber.core.context.BaseContextHandler;
import com.faber.core.exception.BuzzException;
import com.faber.core.service.DictService;
import com.faber.core.vo.query.QueryParams;
import com.faber.core.web.biz.BaseBiz;
import com.faber.core.vo.query.Condition;
import com.faber.core.vo.query.ConditionGroup;
import com.faber.core.vo.query.enums.ConditionOprEnum;
import lombok.Data;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.Serializable;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class BaseReadControllerTest {
    @Data
    @TableName("read_item")
    static class Item {
        @TableId("id")
        private Integer itemKey;
        @FaOptionLabel
        private String crtUser;
    }

    interface ItemMapper extends FaBaseMapper<Item> {}
    static class ItemBiz extends BaseBiz<ItemMapper, Item> {
        int decoratedRows;
        int detailCalls;

        @Override
        public void decorateOne(Item item) {
            detailCalls++;
            item.setCrtUser("decorated");
        }

        @Override
        public void decorateList(List<Item> rows) {
            decoratedRows = rows.size();
        }
    }
    static class Controller extends BaseReadController<ItemBiz, Item, Integer> {}

    private static final Controller controller = new Controller();

    @BeforeAll
    static void prepare() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:read_limit;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(source);
        db.execute("create table read_item(id int primary key, crt_user varchar)");
        db.execute("insert into read_item select x, case when x=1 then 'bob' else 'alice' end from system_range(1,1003)");
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        var config = new MybatisConfiguration();
        config.addMapper(ItemMapper.class);
        factory.setConfiguration(config);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        factory.setPlugins(interceptor);
        var sessions = new SqlSessionTemplate(factory.getObject());
        controller.baseBiz = new ItemBiz();
        ReflectionTestUtils.setField(controller.baseBiz, "baseMapper", sessions.getMapper(ItemMapper.class));
        ReflectionTestUtils.setField(controller.baseBiz, "dictService", mock(DictService.class));
    }

    @BeforeEach
    void login() {
        BaseContextHandler.setUserId("alice");
    }

    @AfterEach
    void logout() {
        BaseContextHandler.remove();
    }

    private QueryParams query(int size) {
        var params = new QueryParams();
        params.setSorter("id asc");
        params.setPageSize(size);
        return params;
    }

    @Test
    void optionsUseMappedKeyAndRespectLimitAndSort() {
        var params = new QueryParams();
        var rows = controller.options(params).getData();
        assertEquals(1000, rows.size());
        assertEquals(1, rows.get(0).value());
        assertEquals("bob", rows.get(0).label());
        params.setSorter("id desc");
        assertEquals(1003, controller.options(params).getData().get(0).value());
    }

    @Test
    void typedKeysUseBusinessBatchDeleteMethods() {
        var crud = new BaseController<ItemBiz, Item, Integer>() {};
        crud.baseBiz = mock(ItemBiz.class);
        var ids = List.of(7, 9);
        crud.removeBatchByIds(ids);
        crud.removePerBatchByIds(ids);
        verify(crud.baseBiz).removeBatchByIds(List.<Serializable>of(7, 9));
        verify(crud.baseBiz).removePerBatchByIds(List.<Serializable>of(7, 9));
    }

    @Test
    void missingDetailsAndBatchQueriesSkipSingleRowDecoration() {
        var biz = controller.baseBiz;
        biz.detailCalls = 0;
        assertNull(controller.getDetail(0).getData());
        assertEquals(0, biz.detailCalls);
        assertEquals("decorated", controller.getDetail(1).getData().getCrtUser());
        assertEquals(1, biz.detailCalls);
        controller.page(query(10));
        assertEquals(10, biz.decoratedRows);
        assertEquals(1, biz.detailCalls);
    }

    @Test
    void oversizedPagesUseActualOffsetAndPreserveTotals() {
        var first = controller.page(query(2000)).getData();
        assertEquals(1000, first.getRows().size());
        assertEquals(1003, first.getTotal());
        assertEquals(1000, first.getPagination().getPageSize());
        var next = query(2000);
        next.setCurrent(2);
        var second = controller.page(next).getData();
        assertEquals(3, second.getRows().size());
        assertEquals(1001, second.getRows().get(0).getItemKey());
        assertEquals(1002, controller.minePage(query(2000)).getData().getTotal());
        assertEquals(1003L, controller.count(query(2000)).getData());
    }

    @Test
    void personalQueriesOverrideSubmittedOwnerAndMatchPageTotals() {
        var other = query(10);
        other.getQuery().put("crtUser", "bob");
        assertEquals(1002L, controller.mineCount(other).getData());
        BaseContextHandler.setUserId("bob");
        assertEquals(1L, controller.mineCount(query(10)).getData());
        assertEquals(1L, controller.minePage(query(10)).getData().getTotal());
        assertEquals(1, controller.mineList(query(10)).getData().size());
        BaseContextHandler.remove();
        assertThrows(BuzzException.class, () -> controller.mineCount(query(10)));
    }

    @Test
    void existenceAndCountsRespectFiltersRegardlessOfPage() {
        var filter = query(10);
        filter.setCurrent(5);
        filter.getQuery().put("id#$max", 1);
        assertTrue(controller.exists(filter).getData());
        assertEquals(0L, controller.mineCount(filter).getData());
        filter.getQuery().put("id#$max", 0);
        assertFalse(controller.exists(filter).getData());
        assertEquals(0L, controller.count(filter).getData());
    }

    @Test
    void pageAndTopNRespectBounds() {
        for (int size : new int[]{1, 999, 1000, 1001, Integer.MAX_VALUE}) {
            assertEquals(Math.min(size, 1000), controller.baseBiz.selectPageByQuery(query(size)).getData().getRows().size());
            assertEquals(Math.min(size, 1000), controller.listN(size, query(10)).getData().size());
        }
    }

    @Test
    void listLimitsDoNotChangeInternalQueries() {
        assertEquals(1000, controller.all().getData().size());
        assertEquals(1000, controller.list(query(10)).getData().size());
        var mine = controller.mineList(query(10)).getData();
        assertEquals(1000, mine.size());
        assertEquals(2, mine.get(0).getItemKey());
        assertEquals(1003, controller.baseBiz.list(query(10)).size());
        assertEquals(1003, controller.baseBiz.list().size());
    }

    @Test
    void advancedFiltersApplyBeforeLimitAndDecoration() {
        var filter = new Condition();
        filter.setKey("crtUser");
        filter.setOpr(ConditionOprEnum.EQ);
        filter.setValue("alice");
        var group = new ConditionGroup();
        group.setCondList(List.of(filter));
        var pageQuery = query(10);
        pageQuery.addConditionGroup(group);
        var rows = controller.list(pageQuery).getData();
        assertEquals(2, rows.get(0).getItemKey());
        assertEquals(1001, rows.get(999).getItemKey());
        assertEquals(1000, controller.baseBiz.decoratedRows);
        var exportQuery = query(10);
        exportQuery.addConditionGroup(group);
        assertEquals(1002, controller.baseBiz.list(exportQuery).size());
        assertEquals(1002, controller.baseBiz.decoratedRows);
    }

    @Test
    void batchKeepsFirstOccurrenceAndSkipsMissingIds() {
        var rows = controller.getByIds(List.of(42, 0, 3, 42, 1)).getData();
        assertEquals(List.of(42, 3, 1), rows.stream().map(Item::getItemKey).toList());
        assertTrue(controller.getByIds(List.of()).getData().isEmpty());
        assertTrue(controller.getByIds(List.of(0)).getData().isEmpty());
        assertEquals(1, controller.baseBiz.getByIds(List.of(42L)).size());
    }

    @Test
    void batchReturnsFirstThousandMatchingIds() {
        var ids = IntStream.rangeClosed(0, 1003).boxed().toList();
        var rows = controller.getByIds(ids).getData();
        assertEquals(1000, rows.size());
        assertEquals(1000, rows.get(999).getItemKey());
    }
}
