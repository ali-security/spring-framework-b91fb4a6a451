/*
 * Copyright 2002-2016 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.web.servlet.view.script;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.script.Invocable;
import javax.script.ScriptEngine;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ExpectedException;

import org.springframework.beans.DirectFieldAccessor;
import org.springframework.context.ApplicationContextException;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.test.MockHttpServletRequest;
import org.springframework.mock.web.test.MockHttpServletResponse;
import org.springframework.mock.web.test.MockServletContext;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

import static org.junit.Assert.*;
import static org.mockito.BDDMockito.*;

/**
 * Unit tests for {@link ScriptTemplateView}.
 *
 * @author Sebastien Deleuze
 */
public class ScriptTemplateViewTests {

	private static final String CLASSPATH_SCRIPT_LOCATION = "classpath:org/springframework/web/servlet/view/script/";

	private static final String OUTSIDE_LOCATION = "classpath:org/springframework/web/servlet/view/testviews.properties";

	private ScriptTemplateView view;

	private ScriptTemplateConfigurer configurer;

	private StaticWebApplicationContext wac;

	@Rule
	public ExpectedException expectedException = ExpectedException.none();


	@Before
	public void setup() {
		this.configurer = new ScriptTemplateConfigurer();
		this.wac = new StaticWebApplicationContext();
		this.wac.getBeanFactory().registerSingleton("scriptTemplateConfigurer", this.configurer);
		this.view = new ScriptTemplateView();
	}


	@Test
	public void missingTemplate() throws Exception {
		MockServletContext servletContext = new MockServletContext();
		this.wac.setServletContext(servletContext);
		this.wac.refresh();
		this.view.setResourceLoaderPath("classpath:org/springframework/web/servlet/view/script/");
		this.view.setUrl("missing.txt");
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.configurer.setRenderFunction("render");
		this.view.setApplicationContext(this.wac);
		assertFalse(this.view.checkResource(Locale.ENGLISH));
	}

	@Test
	public void missingScriptTemplateConfig() throws Exception {
		this.expectedException.expect(ApplicationContextException.class);
		this.view.setApplicationContext(new StaticApplicationContext());
		this.expectedException.expectMessage(contains("ScriptTemplateConfig"));
	}

	@Test
	public void detectScriptTemplateConfigWithEngine() {
		InvocableScriptEngine engine = mock(InvocableScriptEngine.class);
		this.configurer.setEngine(engine);
		this.configurer.setRenderObject("Template");
		this.configurer.setRenderFunction("render");
		this.configurer.setContentType(MediaType.TEXT_PLAIN_VALUE);
		this.configurer.setCharset(StandardCharsets.ISO_8859_1);
		this.configurer.setSharedEngine(true);

		DirectFieldAccessor accessor = new DirectFieldAccessor(this.view);
		this.view.setApplicationContext(this.wac);
		assertEquals(engine, accessor.getPropertyValue("engine"));
		assertEquals("Template", accessor.getPropertyValue("renderObject"));
		assertEquals("render", accessor.getPropertyValue("renderFunction"));
		assertEquals(MediaType.TEXT_PLAIN_VALUE, accessor.getPropertyValue("contentType"));
		assertEquals(StandardCharsets.ISO_8859_1, accessor.getPropertyValue("charset"));
		assertEquals(true, accessor.getPropertyValue("sharedEngine"));
	}

	@Test
	public void detectScriptTemplateConfigWithEngineName() {
		this.configurer.setEngineName("nashorn");
		this.configurer.setRenderObject("Template");
		this.configurer.setRenderFunction("render");

		DirectFieldAccessor accessor = new DirectFieldAccessor(this.view);
		this.view.setApplicationContext(this.wac);
		assertEquals("nashorn", accessor.getPropertyValue("engineName"));
		assertNotNull(accessor.getPropertyValue("engine"));
		assertEquals("Template", accessor.getPropertyValue("renderObject"));
		assertEquals("render", accessor.getPropertyValue("renderFunction"));
		assertEquals(MediaType.TEXT_HTML_VALUE, accessor.getPropertyValue("contentType"));
		assertEquals(StandardCharsets.UTF_8, accessor.getPropertyValue("charset"));
	}

	@Test
	public void customEngineAndRenderFunction() throws Exception {
		ScriptEngine engine = mock(InvocableScriptEngine.class);
		given(engine.get("key")).willReturn("value");
		this.view.setEngine(engine);
		this.view.setRenderFunction("render");
		this.view.setApplicationContext(this.wac);
		engine = this.view.getEngine();
		assertNotNull(engine);
		assertEquals("value", engine.get("key"));
		DirectFieldAccessor accessor = new DirectFieldAccessor(this.view);
		assertNull(accessor.getPropertyValue("renderObject"));
		assertEquals("render", accessor.getPropertyValue("renderFunction"));
		assertEquals(StandardCharsets.UTF_8, accessor.getPropertyValue("charset"));
	}

	@Test
	public void nonSharedEngine() throws Exception {
		int iterations = 20;
		this.view.setEngineName("nashorn");
		this.view.setRenderFunction("render");
		this.view.setSharedEngine(false);
		this.view.setApplicationContext(this.wac);
		ExecutorService executor = Executors.newFixedThreadPool(4);
		List<Future<Boolean>> results = new ArrayList<>();
		for (int i = 0; i < iterations; i++) {
			results.add(executor.submit(() -> view.getEngine() != null));
		}
		assertEquals(iterations, results.size());
		for (int i = 0; i < iterations; i++) {
			assertTrue(results.get(i).get());
		}
		executor.shutdown();
	}

	@Test
	public void nonInvocableScriptEngine() throws Exception {
		this.view.setEngine(mock(ScriptEngine.class));
		this.view.setApplicationContext(this.wac);
	}

	@Test
	public void nonInvocableScriptEngineWithRenderFunction() throws Exception {
		this.view.setEngine(mock(ScriptEngine.class));
		this.view.setRenderFunction("render");
		this.expectedException.expect(IllegalArgumentException.class);
		this.view.setApplicationContext(this.wac);
	}

	@Test
	public void engineAndEngineNameBothDefined() {
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setEngineName("test");
		this.view.setRenderFunction("render");
		this.expectedException.expect(IllegalArgumentException.class);
		this.view.setApplicationContext(this.wac);
		this.expectedException.expectMessage(contains("'engine' or 'engineName'"));
	}

	@Test
	public void engineSetterAndNonSharedEngine() {
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setRenderFunction("render");
		this.view.setSharedEngine(false);
		this.expectedException.expect(IllegalArgumentException.class);
		this.view.setApplicationContext(this.wac);
		this.expectedException.expectMessage(contains("sharedEngine"));
	}

	@Test // SPR-14210
	public void resourceLoaderPath() throws Exception {
		MockServletContext servletContext = new MockServletContext();
		this.wac.setServletContext(servletContext);
		this.wac.refresh();
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setAttribute(DispatcherServlet.WEB_APPLICATION_CONTEXT_ATTRIBUTE, this.wac);
		MockHttpServletResponse response = new MockHttpServletResponse();
		Map<String, Object> model = new HashMap<>();
		InvocableScriptEngine engine = mock(InvocableScriptEngine.class);
		when(engine.invokeFunction(any(), any(), any(), any())).thenReturn("foo");
		this.view.setEngine(engine);
		this.view.setRenderFunction("render");
		this.view.setApplicationContext(this.wac);
		this.view.setUrl("org/springframework/web/servlet/view/script/empty.txt");
		this.view.render(model, request, response);
		assertEquals("foo", response.getContentAsString());
		DirectFieldAccessor viewAccessor = new DirectFieldAccessor(this.view);
		String[] resourceLoaderPaths = (String[]) viewAccessor.getPropertyValue("resourceLoaderPaths");
		assertArrayEquals(new String[] {"classpath:"}, resourceLoaderPaths);

		response = new MockHttpServletResponse();
		this.view.setResourceLoaderPath("classpath:org/springframework/web/servlet/view/script/");
		this.view.setUrl("empty.txt");
		this.view.render(model, request, response);
		assertEquals("foo", response.getContentAsString());
		resourceLoaderPaths = (String[]) viewAccessor.getPropertyValue("resourceLoaderPaths");
		assertArrayEquals(new String[] {"classpath:org/springframework/web/servlet/view/script/"}, resourceLoaderPaths);

		response = new MockHttpServletResponse();
		this.view.setResourceLoaderPath("classpath:org/springframework/web/servlet/view/script");
		this.view.setUrl("empty.txt");
		this.view.render(model, request, response);
		assertEquals("foo", response.getContentAsString());
		resourceLoaderPaths = (String[]) viewAccessor.getPropertyValue("resourceLoaderPaths");
		assertArrayEquals(new String[] {"classpath:org/springframework/web/servlet/view/script/"}, resourceLoaderPaths);
	}

	@Test  // CVE-2026-22737
	public void getResourceIgnoresLocationsOutsideResourceLoaderPath() {
		initViewWithResourceLoaderPath(CLASSPATH_SCRIPT_LOCATION);

		// Locations relative to the context root must not be resolved through an
		// implicit "" resource loader path, bypassing the configured location.
		assertNull(this.view.getResource("org/springframework/web/servlet/view/testviews.properties"));
		assertNull(this.view.getResource("/org/springframework/web/servlet/view/testviews.properties"));
		assertNull(this.view.getResource("log4j2-test.xml"));
		assertNull(this.view.getResource("/log4j2-test.xml"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsRelativeTraversal() {
		initViewWithResourceLoaderPath(CLASSPATH_SCRIPT_LOCATION);

		// Sanity check: the traversal target does exist, one level above the configured location.
		assertTrue(this.wac.getResource(OUTSIDE_LOCATION).exists());
		// A template inside the configured location is still resolved.
		assertNotNull(this.view.getResource("empty.txt"));

		assertNull(this.view.getResource("../testviews.properties"));
		assertNull(this.view.getResource("nashorn/../../testviews.properties"));
		assertNull(this.view.getResource("/../testviews.properties"));
		assertNull(this.view.getResource("  /  /../testviews.properties"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsBackslashTraversal() {
		initViewWithResourceLoaderPath(CLASSPATH_SCRIPT_LOCATION);

		assertNull(this.view.getResource("..\\testviews.properties"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsRelativeTraversalWithFileLocation() {
		initViewWithResourceLoaderPath(scriptDirectoryUrl());

		// A template inside the configured location is still resolved.
		assertNotNull(this.view.getResource("empty.txt"));

		assertNull(this.view.getResource("../testviews.properties"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsEncodedTraversalWithFileLocation() {
		initViewWithResourceLoaderPath(scriptDirectoryUrl());

		assertNull(this.view.getResource("%2e%2e/testviews.properties"));
		assertNull(this.view.getResource("%252e%252e/testviews.properties"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsUrlAndPrefixedLocations() throws Exception {
		initViewWithResourceLoaderPath(CLASSPATH_SCRIPT_LOCATION);

		// Absolute / URL-prefixed locations are rejected as input paths, so they
		// cannot escape the configured location.
		assertNull(this.view.getResource(OUTSIDE_LOCATION));
		assertNull(this.view.getResource("/" + OUTSIDE_LOCATION));
		assertNull(this.view.getResource(this.wac.getResource(OUTSIDE_LOCATION).getURL().toString()));
		assertNull(this.view.getResource("file:/etc/passwd"));
		assertNull(this.view.getResource("url:file:/etc/passwd"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsEmptyAndProtectedLocations() {
		initViewWithResourceLoaderPath(CLASSPATH_SCRIPT_LOCATION);

		assertNull(this.view.getResource(""));
		assertNull(this.view.getResource("   "));
		assertNull(this.view.getResource("../../../../../WEB-INF/web.xml"));
	}

	@Test  // CVE-2026-22737
	public void getResourceRejectsWebInfLocationsIgnoringCase() {
		initViewWithResourceLoaderPath("classpath:org/springframework/web/servlet/resource/test/");

		// Sanity check: the protected resource does exist under the configured location.
		assertTrue(this.wac.getResource(
				"classpath:org/springframework/web/servlet/resource/test/web-inf/secret.txt").exists());
		assertNotNull(this.view.getResource("foo.css"));

		assertNull(this.view.getResource("web-inf/secret.txt"));
		assertNull(this.view.getResource("/web-inf/secret.txt"));
		assertNull(this.view.getResource("Web-Inf/secret.txt"));
		assertNull(this.view.getResource("web%2Dinf/secret.txt"));

		this.view.setResourceLoaderPath("classpath:org/springframework/web/context/");
		assertTrue(this.wac.getResource("classpath:org/springframework/web/context/WEB-INF/fail.xml").exists());

		assertNull(this.view.getResource("WEB-INF/fail.xml"));
		assertNull(this.view.getResource("/WEB-INF/fail.xml"));
		assertNull(this.view.getResource("web-inf/fail.xml"));
	}

	@Test  // CVE-2026-22737
	public void getResourceAllowsMetaInfLocationsWithDefaultResourceLoaderPath() {
		// Documented WebJars script location, see ScriptTemplateConfigurer#setScripts
		String webJarScript = "/META-INF/resources/webjars/underscorejs/1.8.3/underscore.js";
		assertTrue(new ClassPathResource(webJarScript).exists());

		this.wac.setServletContext(new MockServletContext());
		this.wac.refresh();
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setRenderFunction("render");
		this.view.setScripts(webJarScript);
		// Loads the script through the default "classpath:" resource loader path
		this.view.setApplicationContext(this.wac);

		assertNotNull(this.view.getResource(webJarScript));
		assertNotNull(this.view.getResource("META-INF/resources/webjars/underscorejs/1.8.3/underscore.js"));
		assertNotNull(this.view.getResource("/META-INF/services/javax.script.ScriptEngineFactory"));
	}

	@Test // SPR-13379
	public void contentType() throws Exception {
		MockServletContext servletContext = new MockServletContext();
		this.wac.setServletContext(servletContext);
		this.wac.refresh();
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setAttribute(DispatcherServlet.WEB_APPLICATION_CONTEXT_ATTRIBUTE, this.wac);
		MockHttpServletResponse response = new MockHttpServletResponse();
		Map<String, Object> model = new HashMap<>();
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setRenderFunction("render");
		this.view.setResourceLoaderPath("classpath:org/springframework/web/servlet/view/script/");
		this.view.setUrl("empty.txt");
		this.view.setApplicationContext(this.wac);

		this.view.render(model, request, response);
		assertEquals(MediaType.TEXT_HTML_VALUE + ";charset=" +
				StandardCharsets.UTF_8, response.getHeader(HttpHeaders.CONTENT_TYPE));

		response = new MockHttpServletResponse();
		this.view.setContentType(MediaType.TEXT_PLAIN_VALUE);
		this.view.render(model, request, response);
		assertEquals(MediaType.TEXT_PLAIN_VALUE + ";charset=" +
				StandardCharsets.UTF_8, response.getHeader(HttpHeaders.CONTENT_TYPE));

		response = new MockHttpServletResponse();
		this.view.setCharset(StandardCharsets.ISO_8859_1);
		this.view.render(model, request, response);
		assertEquals(MediaType.TEXT_PLAIN_VALUE + ";charset=" +
				StandardCharsets.ISO_8859_1, response.getHeader(HttpHeaders.CONTENT_TYPE));

	}


	private void initViewWithResourceLoaderPath(String resourceLoaderPath) {
		this.wac.setServletContext(new MockServletContext());
		this.wac.refresh();
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setRenderFunction("render");
		this.view.setResourceLoaderPath(resourceLoaderPath);
		this.view.setApplicationContext(this.wac);
	}

	private String scriptDirectoryUrl() {
		// Derived from a known resource so that the "file:" URL points at the test resources
		// output directory rather than at the (same-named) test classes directory.
		String url = getClass().getResource("/org/springframework/web/servlet/view/script/empty.txt").toString();
		return url.substring(0, url.lastIndexOf('/') + 1);
	}

	private interface InvocableScriptEngine extends ScriptEngine, Invocable {
	}

}
