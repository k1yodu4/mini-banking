// =============================================================================
// Declarative Jenkins CI/CD Pipeline for Mini-Banking on Kubernetes + Harbor
// Designed to run on Jenkins (or Jenkins Agent) hosted on Server Admin
// =============================================================================
pipeline {
    agent any

    options {
        timestamps()
        disableConcurrentBuilds()
        buildDiscarder(logRotator(numToKeepStr: '15'))
        timeout(time: 30, unit: 'MINUTES')
    }

    environment {
        HARBOR_REGISTRY           = 'harbor.lab.local'
        HARBOR_PROJECT            = 'mini-bank'
        K8S_NAMESPACE             = 'mb'
        APP_DOMAIN                = 'minibank.lab.local'
        API_GATEWAY_INTERNAL_URL  = 'http://api-gateway:8080'

        // Configure these two Credential IDs in Jenkins -> Manage Credentials:
        // 1. harbor-credentials   (Kind: Username with password)
        // 2. k8s-admin-kubeconfig (Kind: Secret file - ~/.kube/config pointing to HAProxy:6443)
        HARBOR_CREDENTIALS_ID     = 'harbor-credentials'
        KUBECONFIG_CREDENTIALS_ID = 'k8s-admin-kubeconfig'
    }

    stages {
        stage('1. Checkout & Metadata') {
            steps {
                checkout scm
                script {
                    def shortCommit = sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()
                    env.IMAGE_TAG = "1.0.${env.BUILD_NUMBER}-${shortCommit}"
                    echo "Building Mini-Banking release tag: ${env.IMAGE_TAG}"
                }
            }
        }

        stage('2. Automated Unit & Security Tests') {
            steps {
                echo 'Running JUnit 5 business, double-entry ledger & OWASP security tests...'
                sh 'docker run --rm -v "$PWD":/workspace -v /root/.m2:/root/.m2 -w /workspace maven:3.9-eclipse-temurin-21 mvn -B -f services/pom.xml test'
            }
        }

        stage('3. Build Docker Images') {
            steps {
                script {
                    def springServices = [
                        'api-gateway',
                        'auth-service',
                        'customer-service',
                        'core-ledger-service',
                        'saving-service',
                        'audit-service'
                    ]

                    for (svc in springServices) {
                        echo "Building ${svc}:${env.IMAGE_TAG}..."
                        sh """
                            docker build \
                                -f infra/docker/Dockerfile.spring \
                                --build-arg SERVICE_NAME=${svc} \
                                -t ${svc}:${env.IMAGE_TAG} \
                                .
                        """
                    }

                    echo "Building ocr-service:${env.IMAGE_TAG}..."
                    sh """
                        docker build \
                            -f services/ocr-service/Dockerfile \
                            -t ocr-service:${env.IMAGE_TAG} \
                            services/ocr-service
                    """

                    echo "Building frontend:${env.IMAGE_TAG}..."
                    sh """
                        docker build \
                            -f frontend/Dockerfile \
                            --build-arg API_GATEWAY_URL=${API_GATEWAY_INTERNAL_URL} \
                            -t frontend:${env.IMAGE_TAG} \
                            frontend
                    """
                }
            }
        }

        stage('4. Tag & Push to Harbor Registry') {
            steps {
                withCredentials([usernamePassword(
                    credentialsId: "${HARBOR_CREDENTIALS_ID}",
                    usernameVariable: 'HARBOR_USER',
                    passwordVariable: 'HARBOR_PASS'
                )]) {
                    sh 'echo "$HARBOR_PASS" | docker login ${HARBOR_REGISTRY} -u "$HARBOR_USER" --password-stdin'

                    script {
                        def allRepos = [
                            'api-gateway',
                            'auth-service',
                            'customer-service',
                            'core-ledger-service',
                            'saving-service',
                            'audit-service',
                            'ocr-service',
                            'frontend'
                        ]

                        for (repo in allRepos) {
                            sh """
                                docker tag ${repo}:${env.IMAGE_TAG} ${HARBOR_REGISTRY}/${HARBOR_PROJECT}/${repo}:${env.IMAGE_TAG}
                                docker push ${HARBOR_REGISTRY}/${HARBOR_PROJECT}/${repo}:${env.IMAGE_TAG}

                                docker tag ${repo}:${env.IMAGE_TAG} ${HARBOR_REGISTRY}/${HARBOR_PROJECT}/${repo}:latest
                                docker push ${HARBOR_REGISTRY}/${HARBOR_PROJECT}/${repo}:latest
                            """
                        }
                    }
                }
            }
        }

        stage('5. Rolling Deploy to Kubernetes') {
            steps {
                withCredentials([file(
                    credentialsId: "${KUBECONFIG_CREDENTIALS_ID}",
                    variable: 'KUBECONFIG_FILE'
                )]) {
                    sh '''
                        export KUBECONFIG="$KUBECONFIG_FILE"

                        # Apply Namespace, ConfigMap, Ingress TLS, and Zero-Trust NetworkPolicy
                        # Note: 02-secrets.yaml is intentionally NOT overwritten from Git
                        kubectl apply -f infra/k8s/00-namespace.yaml
                        kubectl apply -f infra/k8s/01-configmap.yaml
                        kubectl apply -f infra/k8s/05-ingress-tls.yaml
                        kubectl apply -f infra/k8s/06-network-policy.yaml

                        # Substitute release tag and apply internal + edge Deployments & Services atomically
                        sed "s|:1.0.0|:${IMAGE_TAG}|g" infra/k8s/03-internal-services.yaml | kubectl apply -f -
                        sed "s|:1.0.0|:${IMAGE_TAG}|g" infra/k8s/04-edge-services.yaml | kubectl apply -f -

                        # Verify zero-downtime rollout across all 8 microservices
                        for DEPLOY in audit-service customer-service core-ledger-service auth-service saving-service ocr-service api-gateway frontend; do
                            echo "Waiting for rollout of deployment/${DEPLOY}..."
                            kubectl -n ${K8S_NAMESPACE} rollout status deployment/${DEPLOY} --timeout=180s
                        done
                    '''
                }
            }
        }

        stage('6. Post-Deploy Verification') {
            steps {
                withCredentials([file(
                    credentialsId: "${KUBECONFIG_CREDENTIALS_ID}",
                    variable: 'KUBECONFIG_FILE'
                )]) {
                    sh '''
                        export KUBECONFIG="$KUBECONFIG_FILE"
                        kubectl -n ${K8S_NAMESPACE} get pods,svc,ingress,netpol -o wide

                        # Assert no service accidentally uses NodePort or LoadBalancer
                        NON_CLUSTER_IP=$(kubectl -n ${K8S_NAMESPACE} get svc --no-headers | awk '$2 != "ClusterIP" {print $1}')
                        if [ -n "$NON_CLUSTER_IP" ]; then
                            echo "SECURITY VIOLATION: Found non-ClusterIP services: $NON_CLUSTER_IP"
                            exit 1
                        fi
                    '''
                }
            }
        }
    }

    post {
        always {
            sh 'docker logout ${HARBOR_REGISTRY} || true'
            sh 'docker image prune -f || true'
        }
        failure {
            echo "Pipeline failed! To rollback a specific deployment on Server Admin, run:"
            echo "kubectl -n ${K8S_NAMESPACE} rollout undo deployment/<service-name>"
        }
    }
}
