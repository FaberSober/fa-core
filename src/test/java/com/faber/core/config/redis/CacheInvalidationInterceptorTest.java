package com.faber.core.config.redis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.faber.core.config.redis.annotation.FaCacheIgnore;
import com.faber.core.config.redis.annotation.FaCacheSource;
import com.faber.core.config.redis.interceptor.CacheInvalidationInterceptor;
import org.apache.ibatis.annotations.Update;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.redisson.api.RMapCache;
import org.redisson.api.RedissonClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CacheInvalidationInterceptorTest {
    @TableName("items")
    static class Item {
        @TableId(type = IdType.INPUT)
        public Long id;
        public String title;
        @TableLogic
        public Integer deleted;

        Item(long id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    @FaCacheSource(name = "item", tenant = false)
    interface Items extends BaseMapper<Item> {
        @Update("update items set title='custom' where id=1")
        int rename();

        @FaCacheIgnore
        @Update("update items set hits=hits+1 where id=1")
        int touch();
    }

    interface Other {
        @Update("update items set hits=hits+1 where id=1")
        int touch();
    }

    private Items items;
    private Other other;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private final RMapCache<Object, Object> map = mock(RMapCache.class);

    @BeforeEach
    void setUp() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc = new JdbcTemplate(source);
        jdbc.execute("create table items(id bigint primary key, title varchar, hits int default 0, deleted int default 0)");
        jdbc.update("insert into items(id,title) values (1,'one'), (2,'two')");
        var client = mock(RedissonClient.class);
        when(client.getMapCache("test:cache:global:item")).thenReturn(map);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setPlugins(new CacheInvalidationInterceptor(new FaRedisCache(client, "test")));
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(Items.class);
        session.getConfiguration().addMapper(Other.class);
        items = session.getMapper(Items.class);
        other = session.getMapper(Other.class);
    }

    @AfterEach
    void close() {
        jdbc.execute("shutdown");
    }

    @Test
    void evictsOnlyAffectedKeysAndDeduplicatesInTransaction() {
        assertEquals(1, items.insert(new Item(3, "new")));
        verify(map).fastRemove("3");
        clearInvocations(map);
        tx.executeWithoutResult(status -> {
            assertEquals(1, items.updateById(new Item(1, "changed")));
            assertEquals(1, items.deleteById(1L));
            verifyNoInteractions(map);
        });
        verify(map).fastRemove("1");
        verifyNoMoreInteractions(map);
        assertEquals(1, jdbc.queryForObject("select deleted from items where id=1", Integer.class));
        clearInvocations(map);
        assertEquals(2, items.deleteByIds(List.of(2L, 3L)));
        var keys = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(map).fastRemove(keys.capture());
        assertEquals(java.util.Set.of("2", "3"), java.util.Set.of(keys.getValue()));
    }

    @Test
    void distinguishesPrimaryKeyFromWrapperAndCustomStatements() {
        assertEquals(1, items.updateById(new Item(1, "first")));
        verify(map).fastRemove("1");
        assertEquals(1, items.update(null, Wrappers.<Item>update().eq("id", 2).set("title", "second")));
        verify(map).clear();
        assertEquals(1, items.rename());
        verify(map, times(2)).clear();
        verifyNoMoreInteractions(map);
    }

    @Test
    void rollbackIgnoredAndUnregisteredWritesLeaveCacheUntouched() {
        tx.executeWithoutResult(status -> {
            items.rename();
            status.setRollbackOnly();
        });
        assertEquals("one", jdbc.queryForObject("select title from items where id=1", String.class));
        assertEquals(1, items.touch());
        assertEquals(1, other.touch());
        assertEquals(0, items.deleteById(99L));
        verifyNoInteractions(map);
    }

    @Test
    void unknownScopeClearsRegionOnceOnCommit() {
        tx.executeWithoutResult(status -> {
            items.updateById(new Item(2, "new"));
            items.update(null, Wrappers.<Item>update().eq("id", 2).set("title", "updated"));
            items.rename();
            verifyNoInteractions(map);
        });
        verify(map).clear();
        verifyNoMoreInteractions(map);
    }
}
