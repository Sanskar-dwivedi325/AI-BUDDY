package com.aibuddy.lms.community;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class MaintenanceService {
    record Draft(@NotBlank @Size(max=160) String title,@NotBlank @Size(max=6000) String description,
                 @NotNull Instant startsAt,@NotNull Instant endsAt,@NotBlank @Size(max=64) String timezone,
                 Instant announceAt,Instant reminderAt) {}
    record Announcement(String id,String title,String description,Instant startsAt,Instant endsAt,String timezone,
                        Instant announceAt,Instant reminderAt,Instant publishedAt,Instant remindedAt,
                        Instant cancelledAt,long version) {
        public String getStatus() {
            if (cancelledAt!=null) return "CANCELLED";
            Instant now=Instant.now();
            if (!now.isBefore(endsAt)) return "COMPLETED";
            if (publishedAt==null) return "SCHEDULED";
            return now.isBefore(startsAt) ? "UPCOMING" : "IN_PROGRESS";
        }
    }
    record History(String action,String actor,Instant occurredAt) {}
    record ActiveWindow(Instant endsAt,String timezone) {}
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm z (XXX)",Locale.ENGLISH);
    private final JdbcClient db;
    private final CourseNotifications notifications;
    private final TransactionTemplate tx;

    MaintenanceService(JdbcClient db,CourseNotifications notifications,TransactionTemplate tx) {
        this.db=db;
        this.notifications=notifications;
        this.tx=tx;
    }

    List<Announcement> list(boolean admin,String id) {
        if (id!=null) {
            return db.sql("SELECT * FROM maintenance_announcements WHERE id=? AND (? OR published_at IS NOT NULL)")
                    .params(id,admin).query(MaintenanceService::row).list();
        }
        return db.sql("""
                SELECT * FROM maintenance_announcements WHERE (? OR published_at IS NOT NULL)
                ORDER BY (published_at IS NOT NULL AND cancelled_at IS NULL AND
                          ends_at>CURRENT_TIMESTAMP(6)) DESC, starts_at DESC,id LIMIT 50
                """).param(admin).query(MaintenanceService::row).list();
    }

    List<History> history(String id) {
        return db.sql("""
                SELECT h.action,u.full_name,h.occurred_at FROM maintenance_audit h
                LEFT JOIN users u ON u.id=h.actor_id WHERE h.announcement_id=? ORDER BY h.id DESC
                """).param(id).query((row,index) -> new History(row.getString(1),row.getString(2),
                instant(row,"occurred_at"))).list();
    }

    List<ActiveWindow> activeWindow() {
        return db.sql("""
                SELECT ends_at,zone_id FROM maintenance_announcements
                WHERE published_at IS NOT NULL AND cancelled_at IS NULL AND
                  starts_at<=CURRENT_TIMESTAMP(6) AND ends_at>CURRENT_TIMESTAMP(6)
                ORDER BY ends_at DESC LIMIT 1
                """).query((row,index) -> new ActiveWindow(instant(row,"ends_at"),row.getString("zone_id"))).list();
    }

    @Transactional
    public Announcement create(UUID request,long actor,Draft draft) {
        String id=request.toString();
        var existing=db.sql("SELECT * FROM maintenance_announcements WHERE id=?").param(id)
                .query(MaintenanceService::row).optional();
        if (existing.isPresent()) return existing.get();
        Instant now=Instant.now();
        Instant announce=draft.announceAt()==null ? now : draft.announceAt();
        validate(draft,announce,now,false,null);
        int created = fields(db.sql("""
                INSERT INTO maintenance_announcements(id,title,description,starts_at,ends_at,zone_id,announce_at,reminder_at,created_by)
                VALUES (:id,:title,:description,:start,:end,:zone,:announce,:reminder,:actor)
                ON DUPLICATE KEY UPDATE id=maintenance_announcements.id
                """),draft,announce).param("id",id).param("actor",actor).update();
        var entry=load(id);
        if (created!=0 && entry.version()==0 && history(id).isEmpty()) {
            audit(id,actor,"CREATED");
            if (draft.announceAt()==null) publish(entry,actor);
        }
        return load(id);
    }

    @Transactional
    public Announcement edit(String id,long actor,long version,Draft draft) {
        var entry=load(id);
        requireVersion(entry,version);
        Instant now=Instant.now();
        Instant announce=entry.publishedAt()==null
                ? (draft.announceAt()==null ? now : draft.announceAt()) : entry.announceAt();
        validate(draft,announce,now,entry.publishedAt()!=null,entry.remindedAt());
        fields(db.sql("""
                UPDATE maintenance_announcements SET title=:title,description=:description,starts_at=:start,
                    ends_at=:end,zone_id=:zone,announce_at=:announce,reminder_at=:reminder,version=version+1 WHERE id=:id
                """),draft,announce).param("id",id).update();
        audit(id,actor,"EDITED");
        var updated=load(id);
        if (entry.publishedAt()!=null) {
            clearPending(id);
            send(updated,"updated:" + updated.version(),"MAINTENANCE_UPDATE","Maintenance schedule updated");
        } else if (draft.announceAt()==null) publish(updated,actor);
        return load(id);
    }

    @Transactional
    public Announcement cancel(String id,long actor,long version) {
        var entry=load(id);
        if (entry.cancelledAt()!=null) return entry;
        requireVersion(entry,version);
        db.sql("UPDATE maintenance_announcements SET cancelled_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?")
                .param(id).update();
        audit(id,actor,"CANCELLED");
        if (entry.publishedAt()!=null) {
            clearPending(id);
            send(entry,"cancelled","MAINTENANCE_CANCELLED","Scheduled maintenance cancelled");
        }
        return load(id);
    }

    @Scheduled(fixedDelay=5000)
    void deliverScheduled() {
        for (int handled=0;handled<10;handled++) {
            if (!Boolean.TRUE.equals(tx.execute(status -> {
                var next=db.sql("""
                        SELECT * FROM maintenance_announcements WHERE cancelled_at IS NULL AND ends_at>CURRENT_TIMESTAMP(6)
                          AND ((published_at IS NULL AND announce_at<=CURRENT_TIMESTAMP(6)) OR
                            (published_at IS NOT NULL AND reminded_at IS NULL AND reminder_at<=CURRENT_TIMESTAMP(6)
                             AND starts_at>CURRENT_TIMESTAMP(6)))
                        ORDER BY announce_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                        """).query(MaintenanceService::row).optional();
                next.ifPresent(entry -> {
                    if (entry.publishedAt()==null) publish(entry,null);
                    else {
                        db.sql("UPDATE maintenance_announcements SET reminded_at=CURRENT_TIMESTAMP(6) WHERE id=?")
                                .param(entry.id()).update();
                        audit(entry.id(),null,"REMINDER_SENT");
                        send(entry,"reminder","MAINTENANCE_REMINDER","Upcoming maintenance reminder");
                    }
                });
                return next.isPresent();
            }))) return;
        }
    }

    private void publish(Announcement entry,Long actor) {
        db.sql("UPDATE maintenance_announcements SET published_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?")
                .param(entry.id()).update();
        audit(entry.id(),actor,"PUBLISHED");
        send(entry,"published","MAINTENANCE_NOTICE","Scheduled Server Maintenance Notice");
    }

    private void send(Announcement entry,String action,String kind,String label) {
        ZoneId zone=ZoneId.of(entry.timezone());
        String detail=entry.title() + "\n\n" + entry.description() + "\n\nStart: "
                + DISPLAY.format(entry.startsAt().atZone(zone)) + "\nEnd: " + DISPLAY.format(entry.endsAt().atZone(zone))
                + "\nTimezone: " + zone.getId();
        String prefix="maintenance:" + entry.id() + ":";
        notifications.maintenance(prefix + "published",prefix + action,kind,label,detail,"/maintenance?id=" + entry.id());
    }

    private void clearPending(String id) {
        db.sql("""
                UPDATE user_notifications SET email_available_at=NULL
                WHERE event_key LIKE ? AND email_available_at IS NOT NULL
                """).param("maintenance:" + id + ":%").update();
    }

    private void audit(String id,Long actor,String action) {
        db.sql("INSERT INTO maintenance_audit(announcement_id,actor_id,action) VALUES (?,?,?)")
                .param(1,id).param(2,actor,Types.BIGINT).param(3,action).update();
    }

    private Announcement load(String id) {
        return db.sql("SELECT * FROM maintenance_announcements WHERE id=? FOR UPDATE").param(id)
                .query(MaintenanceService::row).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Announcement not found."));
    }

    private static void requireVersion(Announcement entry,long version) {
        if (entry.version()!=version || entry.cancelledAt()!=null || !entry.endsAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This announcement changed or ended. Reload before making changes.");
        }
    }

    private static void validate(Draft draft,Instant announce,Instant now,boolean published,Instant reminded) {
        try {
            ZoneId.of(draft.timezone());
        } catch (DateTimeException invalid) {
            throw bad("Choose a valid timezone.");
        }
        if (!draft.endsAt().isAfter(draft.startsAt()) || !draft.endsAt().isAfter(now)) {
            throw bad("The maintenance end must be in the future and after the start.");
        }
        if (!published && (!draft.startsAt().isAfter(now) || announce.isBefore(now) || !announce.isBefore(draft.startsAt()))) {
            throw bad("Publish the announcement before the upcoming maintenance starts.");
        }
        Instant reminder=draft.reminderAt();
        if (reminded==null && reminder!=null && (!reminder.isAfter(now) || !reminder.isAfter(announce)
                || !reminder.isBefore(draft.startsAt()))) {
            throw bad("Schedule the reminder after publication and before maintenance begins.");
        }
    }

    private static JdbcClient.StatementSpec fields(JdbcClient.StatementSpec statement,Draft draft,Instant announce) {
        return statement.param("title",draft.title().strip()).param("description",draft.description().strip())
                .param("start",Timestamp.from(draft.startsAt())).param("end",Timestamp.from(draft.endsAt()))
                .param("zone",draft.timezone()).param("announce",Timestamp.from(announce))
                .param("reminder",draft.reminderAt()==null ? null : Timestamp.from(draft.reminderAt()),Types.TIMESTAMP);
    }

    private static Announcement row(ResultSet row,int index) throws SQLException {
        return new Announcement(row.getString("id"),row.getString("title"),row.getString("description"),
                instant(row,"starts_at"),instant(row,"ends_at"),row.getString("zone_id"),instant(row,"announce_at"),
                instant(row,"reminder_at"),instant(row,"published_at"),instant(row,"reminded_at"),
                instant(row,"cancelled_at"),row.getLong("version"));
    }

    private static Instant instant(ResultSet row,String column) throws SQLException {
        var value=row.getTimestamp(column);
        return value==null ? null : value.toInstant();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }
}
