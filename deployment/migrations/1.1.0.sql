-- 仅用于已有的 1.0.x MySQL 8 数据库，停写并备份后执行一次。
-- 不替换现有用户、校区或钱包，不推断历史退款金额及申诉材料归属。

ALTER TABLE order_main
  ADD COLUMN deadline_at datetime NULL COMMENT '当前订单阶段的截止时间',
  ADD INDEX idx_order_deadline (deadline_at, status),
  ADD INDEX idx_hall (school_id, status, create_time, id);

ALTER TABLE order_payment
  ADD COLUMN refund_amount decimal(10,2) NULL COMMENT '退款申请金额，到账以退款成功状态为准',
  ADD COLUMN agent_id bigint NULL COMMENT '下单时校区代理',
  ADD COLUMN platform_share decimal(10,2) NULL,
  ADD COLUMN agent_share decimal(10,2) NULL,
  ADD COLUMN runner_share decimal(10,2) NULL,
  ADD INDEX idx_payment_time (payment_time),
  ADD INDEX idx_refund_time (refund_time);

ALTER TABLE order_attachment
  ADD COLUMN appeal_id bigint NULL COMMENT '对应申诉，历史材料可能为空',
  ADD INDEX idx_attachment_scope (order_id, type, appeal_id);

ALTER TABLE statistics_daily
  ADD INDEX idx_daily_date (create_time);

ALTER TABLE money_recode
  ADD INDEX idx_withdraw_pending (uid, status);

CREATE TABLE IF NOT EXISTS app_settings (
  id tinyint NOT NULL PRIMARY KEY,
  settings json NOT NULL,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='后台运行设置';

-- 普通下单用户通过取消或申诉退款，直接退款保留给后台审核人员。
DELETE FROM role_perm WHERE role_id = 3 AND perm_id = 2303
  AND EXISTS (SELECT 1 FROM perm WHERE id = 2303 AND perms = 'order:order:refund');
