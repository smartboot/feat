// @ts-check
import {defineConfig} from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightImageZoomPlugin from "starlight-image-zoom";
import starlightScrollToTop from 'starlight-scroll-to-top';
import mermaid from 'astro-mermaid';
import starlightLlmsTxt from 'starlight-llms-txt';

export default defineConfig({
    site: 'https://smartboot.tech/',
    base: '/feat',
    trailingSlash: "always",
    integrations: [
        mermaid({ theme: 'forest', autoTheme: true }),
        starlight({
            title: 'FEAT',
            logo: { src: './src/assets/feat_logo_v2.svg' },
            customCss: ['./src/styles/custom.css'],
            head: [
                {
                    tag: 'meta',
                    attrs: {
                        name: 'keywords',
                        content: 'smart-http,feat,web,java web,web服务器,java服务器,高性能web服务器',
                    }
                },
                {
                    tag: 'meta',
                    attrs: {
                        name: 'description',
                        content: 'Feat Cloud 面向 Java 业务应用开发，基于编译期生成的业务应用模型；Feat AI 与 Feat Core 提供底层能力',
                    }
                },
                {
                    tag: 'script',
                    content: `
                var _hmt = _hmt || [];
                (function() {
                  var hm = document.createElement("script");
                  hm.src = "https://hm.baidu.com/hm.js?ee8630857921d8030d612dbd7d751b55";
                  var s = document.getElementsByTagName("script")[0];
                  s.parentNode.insertBefore(hm, s);
                })();
          `
                }
            ],
            social: [
                {icon: 'github', label: 'GitHub', href: 'https://github.com/smartboot/feat'},
                {icon: 'seti:git', label: 'Gitee', href: 'https://gitee.com/smartboot/feat'}
            ],
            plugins: [
                starlightLlmsTxt({
                    description: 'Feat Java 开发文档。Core 与 AI 采用 Apache 2.0，企业使用 Cloud 需通过赞助获取 Feat Cloud License。',
                    details: '先按任务选择下方专题。开发业务应用从 Feat Cloud 快速开始和应用模板入手。跨模块检索再读取 llms-full.txt，版本变更见版本历史。',
                    optionalLinks: [
                        { label: 'Cloud 应用 AGENTS.md 模板', url: 'https://smartboot.tech/feat/feat-cloud-AGENTS.md' },
                        { label: '版本历史', url: 'https://smartboot.tech/feat/guides/version_history/' },
                        { label: '授权说明', url: 'https://smartboot.tech/feat/sponsors/' },
                    ],
                    customSets: [
                        {
                            label: '认识 Feat',
                            description: '理解 Feat 的设计目标、模块关系与适用边界',
                            paths: ['guides', 'guides/**', 'sponsors', 'sponsors.mdx'],
                        },
                        {
                            label: '开始使用 Feat Cloud',
                            description: '从 Cloud 快速开始，进入注解式业务应用开发',
                            paths: ['cloud', 'cloud/index', 'cloud/index.mdx'],
                        },
                        {
                            label: 'AI 辅助开发 Feat Cloud',
                            description: '让 AI 编程助手依据官方知识生成、编译和验证 Feat Cloud 应用',
                            paths: ['building/ai-coding-guide', 'building/ai-coding-guide.mdx'],
                        },
                        {
                            label: '构建业务应用',
                            description: '从第一个接口到完整业务案例',
                            paths: ['building', 'building/**'],
                        },
                        {
                            label: 'Feat Cloud 开发指南',
                            description: 'Controller、Bean、配置、数据库与 Cloud 运行模型',
                            paths: ['cloud', 'cloud/**'],
                        },
                        {
                            label: '生产实践',
                            description: '迁移、安全、部署、性能、测试与故障排查',
                            paths: ['practices/**'],
                        },
                        {
                            label: 'Feat AI',
                            description: '模型、Embedding、Agent 与工具协作能力',
                            paths: ['ai', 'ai/**'],
                        },
                        {
                            label: 'Feat Core',
                            description: 'HTTP Server、HTTP Client 与底层网络能力',
                            paths: ['server', 'server/**', 'client', 'client/**'],
                        },
                        {
                            label: '技术参考',
                            description: '性能测试、版本与其他参考资料',
                            paths: ['appendix/**'],
                        },
                    ],
                }),
                starlightImageZoomPlugin(),
                starlightScrollToTop({
                    tooltipText: '回到顶部',
                    showTooltip: true,
                    threshold: 20,
                    borderRadius: '50',
                    showProgressRing: true,
                    progressRingColor: '#e77b2d',
                })
            ],
            defaultLocale: 'root',
            locales: {
                root: { label: '简体中文', lang: 'zh-CN' },
            },
            lastUpdated: true,
            editLink: {
                baseUrl: 'https://github.com/smartboot/feat/edit/master/pages/',
            },
            sidebar: [
                {
                    label: '认识 Feat',
                    items: [{autogenerate: {directory: 'guides'}}],
                },
                {
                    label: '开始使用',
                    badge: '开发者',
                    items: [
                        {label: 'Feat Cloud 快速开始', link: '/cloud/'},
                        {label: 'Feat Core 服务端', link: '/server/'},
                        {label: 'Feat AI', link: '/ai/'},
                    ],
                },
                {
                    label: 'AI 编程资料',
                    badge: 'AI 专用',
                    collapsed: true,
                    items: [
                        {label: '按专题检索 · llms.txt', link: 'https://smartboot.tech/feat/llms.txt'},
                        {label: '全量文档 · llms-full.txt', link: 'https://smartboot.tech/feat/llms-full.txt'},
                        {label: '应用约定 · AGENTS.md', link: 'https://smartboot.tech/feat/feat-cloud-AGENTS.md'},
                    ],
                },
                {
                    label: '构建业务应用',
                    items: [{autogenerate: {directory: 'building'}}],
                },
                {
                    label: 'Feat Cloud 开发指南',
                    items: [{autogenerate: {directory: 'cloud'}}, 'sponsors'],
                },
                {
                    label: '生产实践',
                    items: [{autogenerate: {directory: 'practices'}}],
                },
                {
                    label: 'Feat AI',
                    items: [{autogenerate: {directory: 'ai'}}],
                },
                {
                    label: 'Feat Core',
                    items: [{
                        label: '服务端',
                        items: [{autogenerate: {directory: 'server'}}],
                    },{
                        label: '客户端',
                        items: [
                            {label: '客户端快速开始', link: '/client/'},
                            {autogenerate: {directory: 'client'}},
                        ],
                    }],
                },
                {
                    label: '技术参考',
                    items: [{autogenerate: {directory: 'appendix'}}],
                },
            ],
        }),
    ],
});
