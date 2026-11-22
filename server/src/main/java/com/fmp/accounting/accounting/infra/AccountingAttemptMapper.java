package com.fmp.accounting.accounting.infra;

import com.fmp.accounting.accounting.domain.AccountingAttempt;
import org.apache.ibatis.annotations.Mapper;

/**
 * accounting_attempt Mapper（属主：accounting；append-only 逐条处理历史，§7.3）。
 */
@Mapper
public interface AccountingAttemptMapper {

    /**
     * 追加一条处理历史（不更新；重跑产生新 attempt）。
     */
    int insert(AccountingAttempt attempt);
}
