const appealStates: Record<number, { color: string; text: string }> = {
  0: { color: 'error', text: '已驳回' },
  1: { color: 'success', text: '已通过' },
  2: { color: 'processing', text: '待处理' },
};

export function appealStatus(status?: number) {
  return appealStates[status ?? -1] ?? { color: 'default', text: '未知状态' };
}

export function canCancelOrder(status?: number) {
  return status !== undefined && [0, 1, 2, 3].includes(status);
}
