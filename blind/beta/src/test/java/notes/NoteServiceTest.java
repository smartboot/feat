package notes;

import notes.mapper.NoteMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NoteServiceTest {
    @Test
    void scopesReadsAndDeletesToOwner() throws Exception {
        JdbcDataSource db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:note_test");
        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), db));
        config.addMapper(NoteMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(true);
             var statement = session.getConnection().createStatement();
             var schema = getClass().getResourceAsStream("/mybatis/ddl/schema.sql")) {
            statement.execute(new String(schema.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            NoteService service = new NoteService();
            service.setNoteMapper(session.getMapper(NoteMapper.class));
            assertNull(service.create(null, "private"));
            assertNull(service.create("alice", "   "));
            Note note = service.create("alice", "  private  ");
            String id = note.getId();
            assertTrue(service.list("bob").isEmpty());
            assertNull(service.find("bob", id));
            assertFalse(service.delete("bob", id));
            assertEquals("private", service.find("alice", id).getTitle());
            assertTrue(service.delete("alice", id));
            assertNull(service.find("alice", id));
        }
    }
}
