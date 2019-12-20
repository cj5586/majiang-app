Maven的使用
======

1、需要本地安装Maven（[Maven安装](https://www.cnblogs.com/eagle6688/p/7838224.html)）

2、需要Maven编译项目，具体的编译方法：

+ 使用DOS或者Linux，首先需要跳到项目路径下，运行以下命令编译项目

    mvn compile

    Maven会自动编译项目，编译完成的.class文件将会出现在target/classes目录下

+ 如果不想直接运行.class文件，可以将其打包：

    mvn package 

    打包完成后，会在target目录下生成一个JAR文件，文件名由`<artifactId>` 和 `<version>`组成。

    把此文件复制到tomcat对应的目录下，运行tomcat也可以实现同样的效果

+ 编译完成后即可使用idea或eclipse等直接运行，也可以通过容器把打包好的文件放入容器内运行，
类似于放置在tomcat里的/CATALINA_HOME/webapps/里，然后到/bin目录下运行startup.bat（for Windowns）
或startup.sh（for Linux）

#### 建议使用idea开发项目，eclipse没试过，可能会报错

![效果图](https://gitee.com/cj5586/majiang/raw/master/src/main/resources/static/images/majiang.png)


#### 作者的联系方式：
###### 邮箱：cj5586@qq.com
###### 微信：cj5586