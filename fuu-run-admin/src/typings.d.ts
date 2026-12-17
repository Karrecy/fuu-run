declare module 'slash2';
declare module '*.css';
declare module '*.less';
declare module '*.scss';
declare module '*.sass';
declare module '*.svg';
declare module '*.png';
declare module '*.jpg';
declare module '*.jpeg';
declare module '*.gif';
declare module '*.bmp';
declare module '*.tiff';
declare module 'omit.js';
declare module 'numeral';
declare module '@antv/data-set';
declare module 'mockjs';
declare module 'react-fittext';
declare module 'bizcharts-plugin-slider';

declare const REACT_APP_ENV: 'test' | 'dev' | 'pre' | false;

declare namespace API {
  type CurrentUser = { user: User; permissions: string[]; config: FuuConfig };
  type LoginResult = { status?: string; type?: string };

  type DateFilters = Partial<Record<`params[${string}]`, string>>;
  interface ChatInitData {
    agentAvatar: string;
    agentId: number;
    runnerAvatar: string;
    userAvatar: string;
    agentName: string;
    userName: string;
    userId: number;
    adminName: string;
    adminAvatar: string;
    runnerName: string;
    schoolId: number;
    adminId: number;
    runnerId: number;
    schoolName: string;
    schoolLogo: string;
  }
  type Server = {
    cpu: { used: number; cpuNum: number; sys: number; free: number };
    mem: { usage: number; total: number; used: number; free: number };
    jvm: { version: string; startTime: string; runTime: string; home: string; used: number; max: number; usage: number };
    sys: { computerName: string; osName: string; osArch: string; computerIp: string; userDir: string };
    sysFiles: { typeName: string; sysTypeName: string; total: string; used: string; free: string; usage: number }[];
  };
}
