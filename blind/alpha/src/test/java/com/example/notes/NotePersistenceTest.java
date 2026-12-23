package com.example.notes;

import com.example.notes.mapper.NoteMapper;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.jdbc.ScriptRunner;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotePersistenceTest {
    @TempDir
    Path directory;

    @Test
    void persistsNotesAndRestrictsAccessToTheirOwner() throws Exception {
        var dataSource = new UnpooledDataSource(
                "org.h2.Driver", "jdbc:h2:file:" + directory.resolve("notes"), "sa", "");
        try (var connection = dataSource.getConnection();
             var schema = new InputStreamReader(
                     getClass().getResourceAsStream("/mybatis/ddl/schema.sql"), StandardCharsets.UTF_8)) {
            var runner = new ScriptRunner(connection);
            runner.setStopOnError(true);
            runner.runScript(schema);
        }

        String id;
        try (var session = sessionFactory(dataSource).openSession(true)) {
            var service = new NoteService();
            service.setNoteMapper(session.getMapper(NoteMapper.class));
            assertNull(service.create("alice", "  \t "));
            id = service.create("alice", "  First note  ").getId();
        }

        try (var session = sessionFactory(dataSource).openSession(true)) {
            var service = new NoteService();
            service.setNoteMapper(session.getMapper(NoteMapper.class));
            assertEquals("First note", service.find("alice", id).getTitle());
            assertEquals(1, service.list("alice").size());
            assertTrue(service.list("bob").isEmpty());
            assertNull(service.find("bob", id));
            assertFalse(service.delete("bob", id));
            assertTrue(service.delete("alice", id));
            assertNull(service.find("alice", id));
        }
    }

    private SqlSessionFactory sessionFactory(UnpooledDataSource dataSource) {
        var configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.addMapper(NoteMapper.class);
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
