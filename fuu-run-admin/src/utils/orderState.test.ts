import { appealStatus, canCancelOrder } from './orderState';
import access from '../access';

test('申诉驳回与待处理有明确的状态', () => {
  expect([0, 1, 2, undefined].map(s => appealStatus(s).text)).toEqual(['已驳回', '已通过', '待处理', '未知状态']);
});

test('送达和申诉后的订单不能由后台直接取消', () => {
  expect([0, 1, 2, 3, 4, 5, 10, 11].filter(canCancelOrder)).toEqual([0, 1, 2, 3]);
});

test('平台日报和操作按钮遵循同一权限', () => {
  const perms = 'dashboard:analysis:view';
  const admin = access({ currentUser: { user: { userType: 0 }, permissions: [], config: {} } });
  const agent = access({ currentUser: { user: { userType: 1 }, permissions: [], config: {} } });
  expect(admin.routeFilter({ perms })).toBe(true);
  expect(agent.routeFilter({ perms })).toBe(false);
  expect(agent.hasPerms(perms)).toBe(false);
  expect(access(undefined).hasPerms(perms)).toBe(false);
});
