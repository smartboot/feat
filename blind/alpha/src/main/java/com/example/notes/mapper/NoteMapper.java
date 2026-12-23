package com.example.notes.mapper;

import com.example.notes.Note;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface NoteMapper {
    @Insert("INSERT INTO notes (id, owner_name, title) VALUES (#{note.id}, #{owner}, #{note.title})")
    int insert(@Param("owner") String owner, @Param("note") Note note);

    @Select("SELECT id, title FROM notes WHERE owner_name = #{owner} ORDER BY id")
    List<Note> list(@Param("owner") String owner);

    @Select("SELECT id, title FROM notes WHERE owner_name = #{owner} AND id = #{id}")
    Note find(@Param("owner") String owner, @Param("id") String id);

    @Delete("DELETE FROM notes WHERE owner_name = #{owner} AND id = #{id}")
    int delete(@Param("owner") String owner, @Param("id") String id);
}
