// @ts-check
import {defineConfig} from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightImageZoomPlugin from "starlight-image-zoom";
import starlightScrollToTop from 'starlight-scroll-to-top';
import mermaid from 'astro-mermaid';
import starlightLlmsTxt from 'starlight-llms-txt'

// https://astro.build/config
export default defineConfig({
    site: 'https://smartboot.tech/',
    base: '/feat',
    trailingSlash: "always",
    integrations: [mermaid({
        theme: 'forest',
        autoTheme: true
    }),
        starlight({
            title: 'FEAT',
            logo: {
                src: './src/assets/feat_logo_v2.svg',
            },
            customCss: [
                // 你的自定义 CSS 文件的相对路径
                './src/styles/custom.css',
            ],
            head: [
                {
                    tag: 'meta',
                    attrs: {
                        name: 'keywords',
                        content: 'smart-http,feat,web,java web,web服务器,java服务器,高性能web服务器',
                    }
                }, {
                    tag: 'meta',
                    attrs: {
                        name: 'description',
                        content: 'Feat 是基于 Java 的轻量、高性能 Web 框架，提供 HTTP Server、HTTP Client、AI 能力与编译期业务应用开发模型',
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
            plugins: [starlightLlmsTxt({
                customSets: [
                    {
                        label: '认识 Feat',
                        description: '理解 Feat 的设计目标、模块关系与适用边界',
                        paths: ['guides/**'],
                    },
                    {
                        label: '开始使用 Feat Cloud',
                        description: '从 Cloud 快速开始，进入注解式业务应用开发',
                        paths: ['cloud/index.mdx'],
                    },
                    {
                        label: '构建业务应用',
                        description: '从第一个接口到完整业务案例',
                        paths: ['building/**'],
                    },
                    {
                        label: 'Feat Cloud 开发指南',
                        description: 'Controller、Bean、配置、数据库与 Cloud 运行模型',
                        paths: ['cloud/**'],
                    },
                    {
                        label: '生产实践',
                        description: '迁移、安全、部署、性能、测试与故障排查',
                        paths: ['practices/**'],
                    },
                    {
                        label: 'Feat AI',
                        description: '模型、Embedding、Agent 与工具协作能力',
                        paths: ['ai/**'],
                    },
                    {
                        label: 'Feat Core',
                        description: 'HTTP Server、HTTP Client 与底层网络能力',
                        paths: ['server/**', 'client/**'],
                    },
                    {
                        label: '技术参考',
                        description: '性能测试、版本与其他参考资料',
                        paths: ['appendix/**'],
                    },

            }),starlightImageZoomPlugin(),starlightScrollToTop({
                // Button position
                // Tooltip text
                tooltipText: '回到顶部',
                showTooltip: true,
                // Use smooth scrolling
                // smoothScroll: true,
                // Visibility threshold (show after scrolling 20% down)
                threshold: 20,
                // Customize the SVG icon
                borderRadius: '50',
                // Show scroll progress ring
                showProgressRing: true,
                // Customize progress ring color
                progressRingColor: '#ff6b6b',
            })],
            // 为此网站设置中文为默认语言。
            defaultLocale: 'root',
            locales: {
                root: {
                    label: '简体中文',
                    lang: 'zh-CN',
                },
            },
            // 展示页面最后更新时间与"编辑此页"入口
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
                    items: [
                        {label: 'Feat Cloud 快速开始', link: '/cloud/'},
                        {label: 'Feat Core 服务端', link: '/server/'},
                        {label: 'Feat AI', link: '/ai/'},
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
                        items: [{autogenerate: {directory: 'client'}}],
                    }],
                },
                {
                    label: '技术参考',
                    items: [{autogenerate: {directory: 'appendix'}}],
                },

        }),
    ],
});
