package com.lawdesk.security;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Hands the reason of an administrator's override to the database for as long as the request holds the connection (LD-076): the
 * connection gets {@code lawdesk.override_reason} and {@code lawdesk.override_actor}, and loses them when it is returned to the
 * pool, so the triggers of {@code admin_change_log} log what the request changes and nothing else.
 */
public class OverrideAwareDataSource extends DelegatingDataSource {

    public OverrideAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return mark(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return mark(super.getConnection(username, password));
    }

    private static Connection mark(Connection connection) throws SQLException {
        AdminOverride.Active active = AdminOverride.current();
        if (active == null || active.reason() == null) {
            return connection;
        }
        set(connection, active.actor().toString(), active.reason());
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("close")) {
                try {
                    if (!connection.isClosed()) {
                        set(connection, "", "");
                    }
                } catch (SQLException ignored) {
                    // the pool discards a connection that cannot be reset
                }
            }
            try {
                return method.invoke(connection, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        };
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, handler);
    }

    private static void set(Connection connection, String actor, String reason) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "select set_config('lawdesk.override_actor', ?, false), set_config('lawdesk.override_reason', ?, false)")) {
            statement.setString(1, actor);
            statement.setString(2, reason);
            statement.execute();
        }
    }
}
