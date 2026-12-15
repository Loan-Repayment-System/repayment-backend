package com.repayment.batch.job;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 스레드마다 풀에서 꺼내 아직 돌려주지 않은 커넥션 수를 센다.
 * 다른 스레드의 스케줄러가 커넥션을 써도 섞이지 않도록 풀 전체가 아니라 스레드 단위로 센다.
 * 테스트 클래스 안에 두면 @Nested 클래스와 컨텍스트가 갈라지므로 따로 둔다.
 */
@TestConfiguration(proxyBeanMethods = false)
class ThreadConnectionCounterConfig {

    private static final ThreadLocal<Integer> OPEN_CONNECTIONS = ThreadLocal.withInitial(() -> 0);

    static int openConnections() {
        return OPEN_CONNECTIONS.get();
    }

    private static final List<StatementConnections> STATEMENTS = new CopyOnWriteArrayList<>();

    static List<StatementConnections> statements() {
        return STATEMENTS;
    }

    static void clearStatements() {
        STATEMENTS.clear();
    }

    /**
     * 쿼리를 보내는 순간 그 스레드가 쥔 커넥션 수. 매퍼 메서드 이름으로 남긴다.
     */
    record StatementConnections(String statementId, int openConnections) {
    }

    // 커넥션을 받은 뒤에 불리는 prepare에서 세야 트랜잭션 없이 부른 매퍼의 커넥션도 들어간다.
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare",
            args = {Connection.class, Integer.class}))
    static class StatementConnectionRecorder implements Interceptor {

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            MappedStatement statement = (MappedStatement) SystemMetaObject.forObject(invocation.getTarget())
                    .getValue("delegate.mappedStatement");
            String id = statement.getId();
            STATEMENTS.add(new StatementConnections(id.substring(id.lastIndexOf('.', id.lastIndexOf('.') - 1) + 1),
                    openConnections()));
            return invocation.proceed();
        }
    }

    @Bean
    StatementConnectionRecorder statementConnectionRecorder() {
        return new StatementConnectionRecorder();
    }

    @Bean
    static BeanPostProcessor threadConnectionCountingDataSource() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource dataSource && !(bean instanceof CountingDataSource)) {
                    return new CountingDataSource(dataSource);
                }
                return bean;
            }
        };
    }

    private static class CountingDataSource extends DelegatingDataSource {

        CountingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return counted(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return counted(super.getConnection(username, password));
        }

        // 꺼낸 스레드의 수를 늘리고, close가 처음 불릴 때 그 스레드의 수를 줄인다.
        private Connection counted(Connection connection) {
            OPEN_CONNECTIONS.set(OPEN_CONNECTIONS.get() + 1);
            Thread owner = Thread.currentThread();
            AtomicBoolean closed = new AtomicBoolean();
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                        if (method.getName().equals("close") && closed.compareAndSet(false, true)
                                && owner == Thread.currentThread()) {
                            OPEN_CONNECTIONS.set(OPEN_CONNECTIONS.get() - 1);
                        }
                        try {
                            return method.invoke(connection, args);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    });
        }
    }
}
