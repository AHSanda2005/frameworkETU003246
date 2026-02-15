package com.example.web;

import java.io.*;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import javax.servlet.*;
import javax.servlet.http.*;
import javax.servlet.annotation.MultipartConfig;

import com.example.util.MultipartHelper;
import com.example.util.JsonConverter;
import com.example.util.ModelView;
import com.example.annotation.*;
import com.example.util.SessionWrapper; 
import com.example.security.AuthManager;
import com.example.security.AuthorizationResult;
import java.util.Properties;



@MultipartConfig
public class FrontController extends HttpServlet {
    private Properties frameworkProperties = new Properties();

    @Override
    public void init() throws ServletException {
        try (InputStream in =
            getServletContext().getResourceAsStream("/WEB-INF/framework.properties")) {

            if (in == null) {
                throw new ServletException("framework.properties not found");
            }
            frameworkProperties.load(in);

        } catch (Exception e) {
            throw new ServletException("Cannot load framework.properties", e);
        }

        ControllerScanner.initialize("com.example.controller", getServletContext());
        ControllerScanner.printAllRoutes();
    }
    @Override
    protected void doPut(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        service(request, response);
    }

    @Override
    protected void doDelete(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        service(request, response);
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {

        response.setContentType("text/html;charset=UTF-8");

        Map<String, Map<String, Method>> routes =
                (Map<String, Map<String, Method>>) getServletContext().getAttribute("routes");

        Map<Method, Object> instances =
                (Map<Method, Object>) getServletContext().getAttribute("instances");

        List<DynamicRouteEntry> dynamicRoutes =
                (List<DynamicRouteEntry>) getServletContext().getAttribute("dynamicRoutes");

        if (routes == null || instances == null || dynamicRoutes == null) {
            throw new ServletException("Routes not initialized in ServletContext");
        }

        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.isEmpty() || path.equals("/")) path = "/index";

        String httpMethod = request.getMethod();
        if ("POST".equalsIgnoreCase(httpMethod)) {
            String override = request.getParameter("_method");
            if (override != null && !override.isEmpty()) {
                httpMethod = override.toUpperCase();
            }
        }

        boolean isMultipart = request.getContentType() != null
        && request.getContentType().toLowerCase().startsWith("multipart/");
        Map<String, byte[]> uploadedFiles = null;
        if (isMultipart) {
            try {
                uploadedFiles = MultipartHelper.saveOnTomcat(request);
                request.setAttribute("__files__", uploadedFiles);
            } catch (Exception e) {
                throw new ServletException("Multipart upload failed", e);
            }
        }


        DynamicRouteEntry matched = null;
        java.util.regex.Matcher matcher = null;
        boolean pathExists = false;

        for (DynamicRouteEntry entry : dynamicRoutes) {
            matcher = entry.pattern.matcher(path);
            if (matcher.matches()) {
                pathExists = true; 
                if (entry.methods.containsKey(httpMethod)) {
                    matched = entry;
                    break; 
                }
            }
        }

        if (matched != null) {
            invokeDynamicRoute(matched, matcher, request, response, httpMethod);
            return;
        } else if (pathExists) {
            response.setStatus(405);
            response.getWriter().println("HTTP 405: Method Not Allowed");
            return;
        }

        Map<String, Method> httpMethods = routes.get(path);

        if (httpMethods != null) {
            Method method = httpMethods.get(httpMethod);

            if (method == null) {
                response.setStatus(405);
                response.getWriter().println("HTTP 405: Method Not Allowed");
                return;
            }

            Object controller = instances.get(method);
            invokeMethod(controller, method, request, response);
            return;
        }
        handleFileRequest(request, response, path);
    }

    private void invokeDynamicRoute(DynamicRouteEntry matched, java.util.regex.Matcher matcher,
                                    HttpServletRequest request, HttpServletResponse response,
                                    String httpMethod)
            throws ServletException, IOException {

        Method method = matched.methods.get(httpMethod);
        Object controller = matched.instance;

        if (method == null) {
            response.setStatus(405);
            response.getWriter().println("HTTP 405: Method Not Allowed");
            return;
        }

        java.util.regex.Pattern groupPattern =
                java.util.regex.Pattern.compile("\\(\\?<([a-zA-Z0-9_]+)>");

        java.util.regex.Matcher gm = groupPattern.matcher(matched.pattern.pattern());

        while (gm.find()) {
            String name = gm.group(1);
            String value = matcher.group(name);
            if (value != null) {
                request.setAttribute(name, value); 
            }
        }

        invokeMethod(controller, method, request, response);
    }

    private void invokeMethod(Object controller, Method method,
                          HttpServletRequest request, HttpServletResponse response)
        throws ServletException, IOException {
        try {

            if (method.isAnnotationPresent(Authorized.class)) {

                Authorized auth = method.getAnnotation(Authorized.class);

                AuthorizationResult result =
                        AuthManager.check(request.getSession(), auth, frameworkProperties);

                if (result == AuthorizationResult.UNAUTHENTICATED) {
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED,
                            "Authentication required");
                    return;
                }

                if (result == AuthorizationResult.FORBIDDEN) {
                    response.sendError(HttpServletResponse.SC_FORBIDDEN,
                            "Access denied");
                    return;
                }
            }
            Object[] args = buildMethodArguments(method, request, response);
            Object result = method.invoke(controller, args);

            if (method.isAnnotationPresent(RESTapi.class)) {
                handleRESTResponse(result, response);
                return;
            }

            if (result instanceof ModelView) {
                ModelView mv = (ModelView) result;
                for (Map.Entry<String, Object> entry : mv.getData().entrySet()) {
                    request.setAttribute(entry.getKey(), entry.getValue());
                }
                String view = mv.getView();
                if (!view.startsWith("/views/")) view = "/views/" + view;
                request.getRequestDispatcher(view).forward(request, response);
            } else if (result instanceof String) {
                try (PrintWriter out = response.getWriter()) {
                    out.println((String) result);
                }
            }
        } catch (Exception e) {
            throw new ServletException("Failed to invoke controller method", e);
        }
    }

    private Object[] buildMethodArguments(Method method,
                                          HttpServletRequest request,
                                          HttpServletResponse response) {

        Class<?>[] paramTypes = method.getParameterTypes();
        java.lang.annotation.Annotation[][] paramAnnotations = method.getParameterAnnotations();

        Object[] args = new Object[paramTypes.length];

        for (int i = 0; i < paramTypes.length; i++) {
        if (paramTypes[i] == HttpServletRequest.class) { args[i] = request; continue; }
        if (paramTypes[i] == HttpServletResponse.class) { args[i] = response; continue; }

        boolean sessionInjected = false;
        for (java.lang.annotation.Annotation annotation : paramAnnotations[i]) {
            if (annotation.annotationType() == com.example.annotation.Session.class
                && paramTypes[i] == SessionWrapper.class) {

                HttpSession httpSession = request.getSession();
                args[i] = new SessionWrapper(httpSession);
                sessionInjected = true;
                break; // stop checking other annotations
            }
        }
        if (sessionInjected) continue;

        if (Map.class.isAssignableFrom(paramTypes[i])
                && request.getAttribute("__files__") != null) {

            args[i] = request.getAttribute("__files__");
            continue;
        }

        if (Map.class.isAssignableFrom(paramTypes[i])) {
            args[i] = buildMapFromRequest(request);
            continue;
        }

        request.getParameterMap().forEach((k, v) -> 
        System.out.println("Param: " + k + " = " + String.join(",", v))
    );

        args[i] = buildArgumentForType(paramTypes[i], request);
    }

        return args;
    }

    private Object convertType(String value, Class<?> type) {
        if (value == null) return null;

        try {
            if (type == int.class || type == Integer.class) return Integer.parseInt(value);
            if (type == double.class || type == Double.class) return Double.parseDouble(value);
            if (type == float.class  || type == Float.class)  return Float.parseFloat(value);
            if (type == boolean.class || type == Boolean.class) return Boolean.parseBoolean(value);

        } catch (Exception e) {
            return null;
        }

        return value; 
    }

    private void handleFileRequest(HttpServletRequest request, HttpServletResponse response, String path)
            throws IOException, ServletException {
        if (path.startsWith("/")) path = path.substring(1);
        if (path.isEmpty()) path = "index.html";

        if (!path.endsWith(".html") && !path.endsWith(".jsp")) {
            if (fileExists(request, "/views/" + path + ".html")) path += ".html";
            else if (fileExists(request, "/views/" + path + ".jsp")) path += ".jsp";
        }

        String fullPath = "/views/" + path;

        if (fileExists(request, fullPath)) {
            if (path.endsWith(".jsp"))
                request.getRequestDispatcher(fullPath).forward(request, response);
            else
                serveHtml(request, response, fullPath);
        } else {
            try (PrintWriter out = response.getWriter()) {
                out.println("<h2>Requested resource not found for URL: " + path + "</h2>");
            }
        }
    }

    private boolean fileExists(HttpServletRequest request, String relativePath) {
        String realPath = getServletContext().getRealPath(relativePath);
        return realPath != null && new File(realPath).exists();
    }

    private void serveHtml(HttpServletRequest request, HttpServletResponse response, String relativePath)
            throws IOException {
        File file = new File(getServletContext().getRealPath(relativePath));
        try (BufferedReader reader = new BufferedReader(new FileReader(file));
             PrintWriter out = response.getWriter()) {
            String line;
            while ((line = reader.readLine()) != null) out.println(line);
        }
    }

    private Map<String, Object> buildMapFromRequest(HttpServletRequest request) {

        Map<String, Object> data = new java.util.HashMap<>();

        Map<String, String[]> parameterMap = request.getParameterMap();

        for (Map.Entry<String, String[]> entry : parameterMap.entrySet()) {

            String key = entry.getKey();
            String[] values = entry.getValue();

            if (values == null) continue;

            if (values.length == 1) {
                data.put(key, values[0]);
            }
            else {
                data.put(key, values);
            }
        }

        return data;
    }
        private Object buildArgumentForType(Class<?> type, HttpServletRequest request) {
        try {
            Object obj = type.getDeclaredConstructor().newInstance();

            // Loop through all fields
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                String paramName = field.getName();
                String paramValue = request.getParameter(paramName);

                if (paramValue != null) {
                    Object value = convertType(paramValue, field.getType());
                    field.set(obj, value);
                }
            }

            return obj;

        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
     private void handleRESTResponse(Object result, HttpServletResponse response) throws IOException {
        response.setContentType("application/json;charset=UTF-8");

        Map<String, Object> jsonResponse = new java.util.HashMap<>();
        jsonResponse.put("status", "success");
        jsonResponse.put("code", 200);
        jsonResponse.put("message", "OK");
        jsonResponse.put("data", result);

        PrintWriter out = response.getWriter();
        out.println(JsonConverter.toJson(jsonResponse));
    }

}
