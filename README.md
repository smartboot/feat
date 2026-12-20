# <img src="logo.svg" width="80" height="80"/> Feat Framework [![Core and AI License](https://img.shields.io/badge/Core%20%26%20AI-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0) [![Ask DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/smartboot/feat)

Feat is a Java 8+ web framework. Choose an entry point based on the code you want to write.

| Task | Start here | First result |
| --- | --- | --- |
| Build a REST API with annotations | [Feat Cloud](https://smartboot.tech/feat/cloud/) | `GET /hello` returns `hello Feat Cloud` |
| Handle HTTP requests directly | [Core server](https://smartboot.tech/feat/server/) | A handler responds on port 8081 |
| Call an HTTP service | [Core client](https://smartboot.tech/feat/client/) | A callback receives the response body |
| Call a language model from Java | [Feat AI](https://smartboot.tech/feat/ai/) | A chat model returns text |
| Use an AI coding assistant | [Cloud project guide](https://smartboot.tech/feat/building/ai-coding-guide/) | A project-specific [AGENTS.md template](pages/public/feat-cloud-AGENTS.md) |

[中文文档](https://smartboot.tech/feat/guides/) · [Troubleshooting](https://smartboot.tech/feat/practices/faq/) · [Documentation index for AI](llms.txt)

## Run your first Feat Cloud endpoint

Use JDK 8+ and Maven 3.6+. Enterprise use of Feat Cloud requires a Feat Cloud License obtained through [project sponsorship](https://smartboot.tech/feat/sponsors/).

Start with the [complete Maven configuration](pages/src/content/docs/cloud/index.mdx) for Feat 2.5.0. The starter brings in the Cloud runtime and the annotation processor that generates routes at compile time.

Save this file as `src/main/java/demo/Bootstrap.java`.

```java
package demo;

import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.RequestMethod;

@Controller
public class Bootstrap {

    @RequestMapping(value = "/hello", method = RequestMethod.GET)
    public String helloWorld() {
        return "hello Feat Cloud";
    }

    public static void main(String[] args) {
        FeatCloud.cloudServer().listen();
    }
}
```

Run these commands from the directory containing `pom.xml`.

```bash
mvn clean compile
mvn org.codehaus.mojo:exec-maven-plugin:3.5.0:java -Dexec.mainClass=demo.Bootstrap
```

In another terminal, run the following command. Expect HTTP 200 with the body `hello Feat Cloud`.

```bash
curl -i http://localhost:8080/hello
```

If the route is missing, check `target/generated-sources/annotations/` for generated Java sources. Rebuild after changing annotations or `feat.yml`. See [how Cloud loads generated services](https://smartboot.tech/feat/cloud/runtime/).

## Performance

![](./pages/src/assets/performance.svg)

Read the [benchmark methodology and results](https://smartboot.tech/feat/appendix/benchmark/) before comparing frameworks for your workload.

## Documentation & Community

### 📚 Learning Resources

- **[Official Documentation](https://smartboot.tech/feat)**: Detailed usage guides and API references
- **[Sample Project](demo/helloworld)**: Minimal Cloud project
- **[Framework contributor instructions](AGENTS.md)**: Rules for editing Feat itself. For application development, use the [Cloud project template](pages/public/feat-cloud-AGENTS.md).
- **[llms.txt](llms.txt)**: Machine-readable documentation entry point ([full text](https://smartboot.tech/feat/llms-full.txt))

### 💬 Getting Support

- **[GitHub Issues](https://github.com/smartboot/feat/issues)**: Report issues or suggest new features
- **[Gitee Issues](https://gitee.com/smartboot/feat/issues)**: Domestic user feedback channel
- **[Enterprise Licensing Solutions](https://smartboot.tech/feat/sponsors/)**: Empowering efficient development and enterprise growth

### 🤝 Contributing

We welcome contributions in all forms:

- **Report Issues**: Help us identify and fix bugs
- **Improve Documentation**: Make documentation clearer and more complete
- **Contribute Code**: Implement new features or fix known issues
- **Share Experience**: Share your experiences and best practices using Feat within the community

Please read our [Contribution Guide](CONTRIBUTING.md) before contributing.

---

## License

Feat Core and Feat AI are licensed under the [Apache License 2.0](LICENSE). Feat Cloud uses a sponsorship-based licensing model: enterprises using Feat Cloud must obtain a Feat Cloud License through project sponsorship. The applicable scope and usage terms are defined by the license issued by the project. See [Sponsorship](https://smartboot.tech/feat/sponsors/).

---

<p align="center">Feat - A Supersonic Java Framework for the Cloud Native Era</p>
<p align="center">High Performance • Low Resource Consumption • Developer Friendly</p>
