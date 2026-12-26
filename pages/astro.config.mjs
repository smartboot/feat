// @ts-check
import { sidebar } from "./sidebar.mjs";
import {defineConfig} from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightImageZoomPlugin from "starlight-image-zoom";
import starlightScrollToTop from 'starlight-scroll-to-top';
import mermaid from 'astro-mermaid';
import { fileURLToPath } from 'node:url';

export default defineConfig({
    site: 'https://smartboot.tech/',
    base: '/feat',
    trailingSlash: "always",
    integrations: [
        {
            name: 'feat-ai-docs',
            hooks: {
                'astro:config:setup'({ injectRoute }) {
                    for (const file of ['llms', 'llms-small', 'llms-full']) {
                        injectRoute({ pattern: '/' + file + '.txt', entrypoint: fileURLToPath(new URL('./src/ai-docs.js', import.meta.url)) });
                        injectRoute({ pattern: '/en/' + file + '.txt', entrypoint: fileURLToPath(new URL('./src/ai-docs.js', import.meta.url)) });
                    }
                    injectRoute({ pattern: '/en/_llms-txt/[slug].txt', entrypoint: fileURLToPath(new URL('./src/ai-topic-en.js', import.meta.url)) });
                    injectRoute({ pattern: '/_llms-txt/[slug].txt', entrypoint: fileURLToPath(new URL('./src/ai-topic.js', import.meta.url)) });
                }
            }
        },
        mermaid({ theme: 'forest', autoTheme: true }),
        starlight({
            title: 'FEAT',
            tableOfContents: { minHeadingLevel: 2, maxHeadingLevel: 3 },
            expressiveCode: { defaultProps: { wrap: false } },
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
                en: { label: 'English', lang: 'en' },
            },
            lastUpdated: true,
            editLink: {
                baseUrl: 'https://github.com/smartboot/feat/edit/master/pages/',
            },
            sidebar,
        }),
    ],
});
