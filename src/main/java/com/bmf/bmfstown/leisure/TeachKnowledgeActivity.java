package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.UUID;

/** 只驱动老师，学生继续运行自己已开始的阅读活动。 */
final class TeachKnowledgeActivity implements LeisureActivity {
    private UUID studentId;
    private TownZone library;
    private SkillType skill;
    private int walkTicks;
    private int teachTicks;
    private int nextLine;
    private boolean openingSpoken;

    static boolean canTeach(int teacherTier, int studentTier) {
        return teacherTier >= 3 && teacherTier - studentTier >= 2;
    }

    @Override
    public boolean canStart(Resident teacher, ServerLevel level) {
        long day = TownCalendar.absoluteDay(level);
        var town = teacher.boundTown();
        if (town == null || teacher.getStatus().lastTeachDay() == day) {
            return false;
        }
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            if (!zone.contains(teacher.blockPosition())) {
                continue;
            }
            var readers = level.getEntitiesOfClass(Resident.class, AABB.encapsulatingFullBlocks(zone.min(), zone.max()),
                    reader -> reader != teacher && Resident.isSameTown(teacher, reader)
                            && canStudy(reader, zone, day));
            readers.sort(Comparator.comparingDouble(teacher::distanceToSqr));
            for (Resident reader : readers) {
                for (SkillType candidate : SkillType.values()) {
                    if (canTeach(teacher.getGrowth().skillTier(candidate), reader.getGrowth().skillTier(candidate))) {
                        this.studentId = reader.getUUID();
                        this.library = zone;
                        this.skill = candidate;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean canStudy(Resident student, TownZone zone, long day) {
        return student.isAlive() && student.getStatus().lastTaughtDay() != day
                && zone.contains(student.blockPosition()) && student.getLeisureGoal().isReadingNow();
    }

    @Override
    public boolean start(Resident teacher, ServerLevel level) {
        return this.studentId != null;
    }

    @Override
    @Occurrence(value="teaching.attempt", topic="teaching.lesson")
    public boolean tick(Resident teacher, ServerLevel level) {
        long day = TownCalendar.absoluteDay(level);
        var town = teacher.boundTown();
        if (!(level.getEntity(this.studentId) instanceof Resident student)
                || !Resident.isSameTown(teacher, student) || !canStudy(student, this.library, day)
                || town == null || !town.zones(TownWandMode.WORK).contains(this.library)
                || teacher.getStatus().lastTeachDay() == day
                || !this.library.contains(teacher.blockPosition())) {
            abort(teacher, level);
            return false;
        }
        if (teacher.distanceToSqr(student) > 1.8D * 1.8D) {
            if (++this.walkTicks <= 300 && NavOps.approach(teacher, student.blockPosition(),
                    1.4D, Speeds.normal()) != NavOps.Nav.STUCK) {
                return true;
            }
            abort(teacher, level);
            return false;
        }
        teacher.getNavigation().stop();
        teacher.getLookControl().setLookAt(student);
        if (!this.openingSpoken && this.teachTicks == this.nextLine) {
            this.openingSpoken = Events.presentOpening(teacher, EventType.TAUGHT_SKILL,
                    Component.translatable(this.skill.displayName()));
            this.nextLine += 40 + level.random.nextInt(41);
        }
        if (++this.teachTicks < 200) {
            return true;
        }
        completeLesson(teacher, student, level, this.skill, day);
        return false;
    }

    @Occurrence(value="teaching.complete", topic="teaching.lesson")
    static void completeLesson(Resident teacher, Resident student, ServerLevel level, SkillType skill, long day) {
        teacher.getStatus().markTeach(day);
        PreferenceActivities.observed(teacher, PreferenceActivities.TEACHING);
        student.getStatus().markTaught(day);
        Events.happenWith(teacher, level, EventType.TAUGHT_SKILL, null, lessonArgs(skill, student));
        Events.happenWith(student, level, EventType.RECEIVED_TEACHING, null, lessonArgs(skill, teacher));
        Friendships.get(level).jointActivity(level, teacher, student, day, Friendships.JointActivity.TEACHING);
    }

    private static Events.Args lessonArgs(SkillType skill, Resident other) {
        String thoughtArg = "teaching:" + skill.getSerializedName() + ":" + other.getName().getString();
        return new Events.Args(null, thoughtArg, null, null, null, skill, java.util.List.of(), other.getUUID());
    }

    @Override
    public void abort(Resident teacher, ServerLevel level) {
        teacher.getNavigation().stop();
    }
}
