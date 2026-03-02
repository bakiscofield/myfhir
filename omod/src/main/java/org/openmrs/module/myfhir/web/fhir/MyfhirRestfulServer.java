package org.openmrs.module.myfhir.web.fhir;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.Enumeration;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.interceptor.api.Hook;
import ca.uhn.fhir.interceptor.api.Pointcut;
import ca.uhn.fhir.rest.api.EncodingEnum;
import ca.uhn.fhir.rest.server.RestfulServer;
import org.openmrs.api.context.Context;
import org.openmrs.module.mycashier.api.ClientService;
import org.openmrs.module.mycashier.api.PrescriptionService;
import org.openmrs.module.myfhir.api.translators.ClientToPatientTranslator;
import org.openmrs.module.myfhir.api.translators.PrescriptionToMedicationRequestTranslator;

public class MyfhirRestfulServer extends RestfulServer {

	private static final long serialVersionUID = 1L;

	public MyfhirRestfulServer() {
		super(FhirContext.forR4());
	}

	@Override
	protected void initialize() throws ServletException {
		ClientService clientService = Context.getRegisteredComponent(
				"clientService", ClientService.class);
		ClientToPatientTranslator translator = new ClientToPatientTranslator();
		registerProvider(new PatientResourceProvider(clientService, translator));

		PrescriptionService prescriptionService = Context.getRegisteredComponent(
				"PrescriptionService", PrescriptionService.class);
		PrescriptionToMedicationRequestTranslator mrTranslator = new PrescriptionToMedicationRequestTranslator();
		registerProvider(new MedicationRequestResourceProvider(prescriptionService, mrTranslator));

		setDefaultResponseEncoding(EncodingEnum.JSON);
		setDefaultPrettyPrint(true);

		// Replace application/fhir+json with application/json so browsers display
		// the response inline instead of downloading it as a file
		registerInterceptor(new Object() {

			@Hook(Pointcut.SERVER_OUTGOING_RESPONSE)
			public void adjustContentType(HttpServletResponse response) {
				String ct = response.getContentType();
				if (ct != null && ct.contains("application/fhir+json")) {
					response.setContentType(ct.replace("application/fhir+json", "application/json"));
				}
			}
		});
	}

	/**
	 * Wraps every incoming request to force the Accept header to application/json.
	 * This ensures HAPI FHIR always serializes as JSON regardless of what the
	 * client (browser, curl, etc.) sends.
	 */
	@Override
	protected void service(HttpServletRequest request, HttpServletResponse response)
			throws ServletException, java.io.IOException {
		super.service(new HttpServletRequestWrapper(request) {
			@Override
			public String getHeader(String name) {
				if ("Accept".equalsIgnoreCase(name)) {
					return "application/json";
				}
				return super.getHeader(name);
			}

			@Override
			public Enumeration<String> getHeaders(String name) {
				if ("Accept".equalsIgnoreCase(name)) {
					return Collections.enumeration(Collections.singletonList("application/json"));
				}
				return super.getHeaders(name);
			}
		}, response);
	}

	/**
	 * OpenMRS routes all module servlets via a single /moduleServlet/* dispatcher.
	 * This causes HAPI FHIR to receive the full path /myfhir/fhirR4Servlet/[resource]
	 * instead of just /[resource]. We strip the module routing prefix here.
	 */
	@Override
	protected String getRequestPath(String requestFullPath, String servletContextPath, String servletPath) {
		String computed = super.getRequestPath(requestFullPath, servletContextPath, servletPath);
		String modulePrefix = "/myfhir/" + getServletName();
		if (computed.startsWith(modulePrefix)) {
			String stripped = computed.substring(modulePrefix.length());
			return stripped.isEmpty() ? "/" : stripped;
		}
		return computed;
	}
}
