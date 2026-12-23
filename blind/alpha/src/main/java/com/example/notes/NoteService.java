package com.example.notes;

import com.example.notes.mapper.NoteMapper;
import java.util.List;
import java.util.UUID;
import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.Bean;

@Bean
public class NoteService {
    @Autowired
    private NoteMapper noteMapper;

    public void setNoteMapper(NoteMapper noteMapper) {
        this.noteMapper = noteMapper;
    }

    public Note create(String owner, String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        Note note = new Note(UUID.randomUUID().toString(), title.strip());
        noteMapper.insert(owner, note);
        return note;
    }

    public List<Note> list(String owner) {
        return noteMapper.list(owner);
    }

    public Note find(String owner, String id) {
        return noteMapper.find(owner, id);
    }

    public boolean delete(String owner, String id) {
        return noteMapper.delete(owner, id) > 0;
    }
}
