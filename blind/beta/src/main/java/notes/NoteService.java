package notes;

import java.util.List;
import java.util.UUID;
import notes.mapper.NoteMapper;
import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.Bean;

@Bean
public class NoteService {
    @Autowired
    private NoteMapper noteMapper;

    public void setNoteMapper(NoteMapper noteMapper) { this.noteMapper = noteMapper; }

    public Note create(String owner, String title) {
        if (owner == null || title == null || title.isBlank()) return null;
        Note note = new Note();
        note.setId(UUID.randomUUID().toString());
        note.setTitle(title.strip());
        return noteMapper.insert(owner, note.getId(), note.getTitle()) == 1 ? note : null;
    }

    public List<Note> list(String owner) {
        return owner == null ? null : noteMapper.list(owner);
    }

    public Note find(String owner, String id) {
        return owner == null ? null : noteMapper.find(owner, id);
    }

    public boolean delete(String owner, String id) {
        return owner != null && noteMapper.delete(owner, id) == 1;
    }
}
