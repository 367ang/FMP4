-- V33 行级守卫增强：来源完整校验豁免冲销凭证分录（P4-10）
-- 依据：概要设计 §7.6-5（系统分录必须关联目标记录与规则快照）、§6.5 条 5（ADR-0005 统一冲销凭证）
-- 说明：冲销凭证（entry_kind=REVERSAL）分录为原凭证分录的复制取反——手工凭证红冲时复制的是
--       手工分录（无目标记录/规则快照），其追溯路径为 reversal_of_voucher_id → 原凭证 → 来源，
--       故「来源完整」约束仅对 NORMAL 系统分录生效；REVERSAL 凭证分录豁免。
--       经 CREATE OR REPLACE posting_entry_line_guard 增强（expand-only，幂等）。

CREATE OR REPLACE FUNCTION posting_entry_line_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    v_kind   VARCHAR;
    v_source VARCHAR;
    v_level  SMALLINT;
BEGIN
    SELECT entry_kind, source_type INTO v_kind, v_source
    FROM voucher WHERE id = NEW.voucher_id;
    IF v_kind = 'NORMAL' AND NEW.amount <= 0 THEN
        RAISE EXCEPTION '普通凭证分录金额必须为正 (voucher_id=%, line_no=%, amount=%)',
            NEW.voucher_id, NEW.line_no, NEW.amount;
    END IF;
    -- 来源完整（§7.6-5）：仅 NORMAL 系统分录强制；REVERSAL 分录追溯走原冲互链（ADR-0005）
    IF v_kind = 'NORMAL' AND v_source = 'SYSTEM'
           AND (NEW.target_record_id IS NULL OR NEW.rule_release_id IS NULL) THEN
        RAISE EXCEPTION '系统分录必须关联目标记录与规则快照 (voucher_id=%, line_no=%)',
            NEW.voucher_id, NEW.line_no;
    END IF;
    -- 分录只落末级（三级）科目：父级科目仅由报表层汇总，重复计入会翻倍（§7.7）
    SELECT level INTO v_level FROM subject WHERE id = NEW.subject_id;
    IF v_level IS NULL OR v_level <> 3 THEN
        RAISE EXCEPTION '分录科目必须为末级三级科目 (voucher_id=%, subject_id=%, level=%)',
            NEW.voucher_id, NEW.subject_id, v_level;
    END IF;
    RETURN NEW;
END;
$$;
