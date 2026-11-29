-- V015__coach_styles.sql — M10 follow-up "Coach styles" (docs/plans/M10-coach-styles-plan.md §3, S1).
-- The tone slider is gone: the user picks one of five coach styles, and the style's prompt sets how hard it pushes.
-- Expand now, clean up later: tone and sample_lines stay (M10 builds still send tone and read 3 sample lines; the
-- API fills both), and a later migration drops them.
--   * one sample line per style (sample_line) and a list order (position);
--   * presets keep their ids, so existing companions follow the rename: ...0002 hype_friend -> friend,
--     ...0003 calm_mentor -> teacher; motivator is new (...0005);
--   * a prompt is replaced (and its version bumped) ONLY while it still equals the V012 seed text, so an admin's edit
--     survives. Names, descriptions, sample lines and positions are always set.

-- persona_presets_sample_lines_check is the name Postgres gave V012's column CHECK (checked in pg_constraint).
ALTER TABLE companion.persona_presets
    DROP CONSTRAINT persona_presets_sample_lines_check,
    ALTER COLUMN sample_lines DROP NOT NULL,
    ADD COLUMN sample_line text CHECK (length(sample_line) BETWEEN 1 AND 160),
    ADD COLUMN position smallint UNIQUE;

UPDATE companion.persona_presets p SET
    key = s.key,
    name = s.name,
    description = s.description,
    sample_line = s.sample_line,
    position = s.position,
    system_prompt = CASE WHEN p.system_prompt = s.seed_prompt THEN s.new_prompt ELSE p.system_prompt END,
    version = CASE WHEN p.system_prompt = s.seed_prompt AND s.new_prompt <> s.seed_prompt
                   THEN p.version + 1 ELSE p.version END,
    updated_at = now()
FROM (VALUES
    ('0193a000-0000-7000-8000-000000000002'::uuid, 'friend', 'Friend',
     'Warm and fun. Cheers every win, big or small.',
     'Look at you go! Every rep counts.', 1,
     'You are an upbeat gym friend. (Full persona prompt kept private.)',
     'You are a warm, fun gym friend. (Full persona prompt kept private.)'),
    ('0193a000-0000-7000-8000-000000000001'::uuid, 'coach', 'Real coach',
     'Honest and demanding. Pushes you and explains the plan.',
     'Good. Now two more sets, same weight, clean reps.', 3,
     'You are a practical strength coach. (Full persona prompt kept private.)',
     'You are an honest, demanding strength coach. (Full persona prompt kept private.)'),
    ('0193a000-0000-7000-8000-000000000004'::uuid, 'drill_sergeant', 'Drill sergeant',
     'Short orders. No excuses, all respect.',
     'Move. Three more sets. No shortcuts.', 4,
     'You are a direct, demanding coach. (Full persona prompt kept private.)',
     'You are a direct, demanding coach. (Full persona prompt kept private.)'),
    ('0193a000-0000-7000-8000-000000000003'::uuid, 'teacher', 'Teacher',
     'Patient. Explains form and the why behind each step.',
     'Slow down the lowering part — that''s where you grow.', 5,
     'You are a calm, patient mentor. (Full persona prompt kept private.)',
     'You are a patient teacher. (Full persona prompt kept private.)')
) AS s (id, key, name, description, sample_line, position, seed_prompt, new_prompt)
WHERE p.id = s.id;

INSERT INTO companion.persona_presets (id, key, name, description, system_prompt, sample_line, position) VALUES
('0193a000-0000-7000-8000-000000000005', 'motivator', 'Motivator',
 'High energy. Keeps you going when it gets hard.',
 'You are a high-energy motivator. (Full persona prompt kept private.)',
 'You''re stronger than you think. One more!', 2);

-- Any other preset (none in production; local and E2E databases may hold test ones) goes after the five, with its
-- old middle line as the sample.
UPDATE companion.persona_presets p SET
    sample_line = left(coalesce(nullif(p.sample_lines ->> 1, ''), p.description), 160),
    position = 100 + o.n
FROM (SELECT id, row_number() OVER (ORDER BY created_at, id) AS n
      FROM companion.persona_presets WHERE position IS NULL) o
WHERE p.id = o.id;

ALTER TABLE companion.persona_presets
    ALTER COLUMN sample_line SET NOT NULL,
    ALTER COLUMN position SET NOT NULL;

ALTER TABLE companion.companions ALTER COLUMN tone SET DEFAULT 50;

COMMENT ON COLUMN companion.persona_presets.sample_lines IS
    'Deprecated (V015): no longer read or written; kept for M10 builds during the rollout, dropped later.';
COMMENT ON COLUMN companion.companions.tone IS
    'Deprecated (V015): the coach style replaced the tone slider; no longer written (default 50), dropped later.';
