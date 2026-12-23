package notes.mapper;

import java.util.List;
import notes.Note;
import org.apache.ibatis.annotations.*;

@Mapper
public interface NoteMapper {
    @Insert("INSERT INTO personal_note(owner_id,id,title) VALUES(#{owner},#{id},#{title})")
    int insert(@Param("owner") String owner, @Param("id") String id, @Param("title") String title);

    @Select("SELECT id,title FROM personal_note WHERE owner_id=#{owner} ORDER BY id")
    List<Note> list(@Param("owner") String owner);

    @Select("SELECT id,title FROM personal_note WHERE owner_id=#{owner} AND id=#{id}")
    Note find(@Param("owner") String owner, @Param("id") String id);

    @Delete("DELETE FROM personal_note WHERE owner_id=#{owner} AND id=#{id}")
    int delete(@Param("owner") String owner, @Param("id") String id);
}
