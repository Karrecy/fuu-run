import React, { useEffect, useState } from 'react';
import { PageContainer } from '@ant-design/pro-components';
import { Alert, message, Card, Col, DatePicker, Row, Statistic, Table } from 'antd';
import dayjs, { type Dayjs } from 'dayjs';
import { statistic } from '@/services/test-swagger/loginController';

const money = (value: number) => '¥' + Number(value).toFixed(2);

export default function Analysis() {
  const [range, setRange] = useState<[Dayjs, Dayjs]>([dayjs().subtract(7, 'day'), dayjs().subtract(1, 'day')]);
  const [rows, setRows] = useState<API.StatisticsDaily[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  useEffect(() => {
    let current = true;
    setBusy(true);
    setError(false);
    setRows([]);
    statistic({
      statisticsDaily: { beginTime: range[0].format('YYYY-MM-DD'), endTime: range[1].format('YYYY-MM-DD') },
      pageQuery: { pageNum: 1, pageSize: 366 },
    }).then(res => {
      if (!current) return;
      if (res.code !== 200) setError(true);
      else setRows(res.rows || []);
    }).catch(() => { if (current) setError(true); })
      .finally(() => { if (current) setBusy(false); });
    return () => { current = false; };
  }, [range]);

  const sum = (key: keyof API.StatisticsDaily) => rows.reduce((total, row) => total + Number(row[key] || 0), 0);
  const cash = (key: keyof API.StatisticsDaily) =>
    rows.reduce((cents, row) => cents + Math.round(Number(row[key] || 0) * 100), 0) / 100;
  const metrics = [
    { title: '下单量', value: sum('totalOrders') },
    { title: '实收金额', value: cash('totalPayment'), prefix: '¥' },
    { title: '退款到账', value: cash('totalRefund'), prefix: '¥' },
    { title: '平台分成', value: cash('platformProfit'), prefix: '¥' },
  ];
  return <PageContainer title="运营日报" subTitle="全平台 · 每日 01:00 汇总前一自然日">
    <Card style={{ marginBottom: 16 }}>
      <DatePicker.RangePicker value={range} allowClear={false}
        disabledDate={date => !date.isBefore(dayjs(), 'day')}
        onChange={dates => {
          if (!dates?.[0] || !dates[1]) return;
          if (dates[1].diff(dates[0], 'day') >= 366) {
            message.info('一次最多查看 366 天，请缩短日期范围');
            return;
          }
          setRange([dates[0], dates[1]]);
        }} />
    </Card>
    {error ? <Alert type="error" showIcon message="日报加载失败，请重新选择日期。" /> : <>
      <Row gutter={[16, 16]}>
        {metrics.map(m => <Col key={m.title} xs={12} lg={6}>
          <Card loading={busy}><Statistic title={m.title} prefix={m.prefix}
            value={rows.length ? m.value : '—'} precision={m.prefix ? 2 : 0} /></Card>
        </Col>)}
      </Row>
      <Card title="按日明细" style={{ marginTop: 16 }}>
        <Table<API.StatisticsDaily> dataSource={rows} rowKey="id" loading={busy}
          scroll={{ x: 1250 }} size="small" pagination={{ pageSize: 14, hideOnSinglePage: true }}
          locale={{ emptyText: '所选日期暂无日报' }}
          columns={[
            { title: '日期', dataIndex: 'createTime', width: 120, fixed: 'left' },
            { title: '下单', dataIndex: 'totalOrders' }, { title: '完成', dataIndex: 'completedOrders' },
            { title: '取消', dataIndex: 'canceledOrders' }, { title: '申诉', dataIndex: 'appealedOrders' },
            { title: '收款', dataIndex: 'totalPayment', render: money },
            { title: '退款', dataIndex: 'totalRefund', render: money },
            { title: '平台分成', dataIndex: 'platformProfit', render: money },
            { title: '代理分成', dataIndex: 'agentProfit', render: money },
            { title: '跑腿员收入', dataIndex: 'runnerProfit', render: money },
            { title: '新增用户', dataIndex: 'newUsers' }, { title: '新增跑腿员', dataIndex: 'newRunners' },
            { title: '独立访客', dataIndex: 'uniqueVisitors' },
          ]} />
        订单以创建日分组，完成和取消取生成日报时的状态。申诉、收款、退款与分成按各自发生日统计。
      </Card>
    </>}
  </PageContainer>;
}
